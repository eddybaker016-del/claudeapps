using System.Globalization;
using Microsoft.Data.Sqlite;

namespace Footprint.Core;

public sealed record Alarm(long Id, long? Program, string Who, ItemKind Kind, string Path, DateTime At);

/// Everything Footprint knows, in one SQLite file. Safe to use from several threads.
public sealed class Store : IDisposable
{
    readonly SqliteConnection db;
    readonly Lock gate = new();
    List<TrackedProgram>? folders; // programs that own a folder, kept in memory because every file event asks

    public Store(string file)
    {
        db = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = file, Pooling = false }.ToString());
        try { db.Open(); Prepare(); }
        catch { db.Dispose(); throw; } // or a damaged file could not be put aside
    }

    void Prepare()
    {
        // AUTOINCREMENT: a number is never given out twice, so a backup can't come back into another program.
        Run("""
            PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000; PRAGMA foreign_keys=ON;
            CREATE TABLE IF NOT EXISTS program(id INTEGER PRIMARY KEY AUTOINCREMENT, parent INTEGER REFERENCES program(id) ON DELETE CASCADE,
              kind INT NOT NULL, name TEXT NOT NULL, folder TEXT NOT NULL, addedBy TEXT NOT NULL, at TEXT NOT NULL,
              installer TEXT NOT NULL, ukey TEXT NOT NULL, ucmd TEXT NOT NULL, complete INT NOT NULL, old INT NOT NULL);
            CREATE TABLE IF NOT EXISTS item(program INTEGER NOT NULL REFERENCES program(id) ON DELETE CASCADE, kind INT NOT NULL,
              path TEXT NOT NULL COLLATE NOCASE, origin INT NOT NULL, addedBy TEXT NOT NULL, at TEXT NOT NULL, before INT NOT NULL, PRIMARY KEY(program, path)) WITHOUT ROWID;
            CREATE INDEX IF NOT EXISTS item_path ON item(path);
            CREATE TABLE IF NOT EXISTS used(program INTEGER PRIMARY KEY REFERENCES program(id) ON DELETE CASCADE, at TEXT NOT NULL);
            CREATE TABLE IF NOT EXISTS alert(id INTEGER PRIMARY KEY, program INTEGER REFERENCES program(id) ON DELETE CASCADE, who TEXT NOT NULL, kind INT NOT NULL, path TEXT NOT NULL, at TEXT NOT NULL, seen INT NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS net(exe TEXT NOT NULL COLLATE NOCASE, month TEXT NOT NULL, bytes INT NOT NULL, PRIMARY KEY(exe, month)) WITHOUT ROWID;
            CREATE TABLE IF NOT EXISTS download(path TEXT PRIMARY KEY COLLATE NOCASE, url TEXT NOT NULL, at TEXT NOT NULL, bytes INT NOT NULL) WITHOUT ROWID;
            CREATE TABLE IF NOT EXISTS place(path TEXT PRIMARY KEY COLLATE NOCASE, download TEXT NOT NULL COLLATE NOCASE REFERENCES download(path) ON UPDATE CASCADE ON DELETE CASCADE) WITHOUT ROWID;
            CREATE INDEX IF NOT EXISTS download_bytes ON download(bytes);
            CREATE TABLE IF NOT EXISTS installer(file TEXT PRIMARY KEY COLLATE NOCASE, hash TEXT NOT NULL) WITHOUT ROWID;
            CREATE TABLE IF NOT EXISTS setting(name TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
            CREATE TABLE IF NOT EXISTS history(at TEXT NOT NULL, program TEXT NOT NULL, what TEXT NOT NULL);
            """);
        // Added in 0.2.18
        if (!Query("SELECT name FROM pragma_table_info('download')", r => r.GetString(0)).Contains("written")) Run("ALTER TABLE download ADD COLUMN written TEXT");
    }

    public void Dispose() { lock (gate) db.Dispose(); }

    // ---- talking to SQLite

    SqliteCommand Cmd(string sql, (string, object?)[] a, SqliteTransaction? t = null)
    {
        var c = db.CreateCommand();
        (c.CommandText, c.Transaction) = (sql, t);
        foreach (var (k, v) in a) c.Parameters.AddWithValue(k, v ?? DBNull.Value);
        return c;
    }
    int Run(string sql, params (string, object?)[] a) { lock (gate) { using var c = Cmd(sql, a); return c.ExecuteNonQuery(); } }
    List<T> Query<T>(string sql, Func<SqliteDataReader, T> f, params (string, object?)[] a)
    {
        lock (gate)
        {
            using var c = Cmd(sql, a);
            using var r = c.ExecuteReader();
            var l = new List<T>();
            while (r.Read()) l.Add(f(r));
            return l;
        }
    }
    static string T(DateTime d) => d.ToUniversalTime().ToString("O");
    static DateTime T(string s) => DateTime.Parse(s, CultureInfo.InvariantCulture, DateTimeStyles.RoundtripKind);

    // ---- programs

    static TrackedProgram ReadProgram(SqliteDataReader r) => new()
    {
        Id = r.GetInt64(0), ParentId = r.IsDBNull(1) ? null : r.GetInt64(1), Kind = (ProgramKind)r.GetInt32(2), Name = r.GetString(3),
        Folder = r.GetString(4), AddedBy = r.GetString(5), InstalledAt = T(r.GetString(6)), Installer = r.GetString(7),
        UninstallKey = r.GetString(8), UninstallCommand = r.GetString(9), Complete = r.GetBoolean(10), Old = r.GetBoolean(11)
    };

    public List<TrackedProgram> Programs() => Query("SELECT * FROM program ORDER BY name COLLATE NOCASE", ReadProgram);
    public TrackedProgram? Get(long id) => Query("SELECT * FROM program WHERE id=$i", ReadProgram, ("$i", id)).FirstOrDefault();
    public List<TrackedProgram> Children(long id) => Query("SELECT * FROM program WHERE parent=$i ORDER BY name COLLATE NOCASE", ReadProgram, ("$i", id));
    /// A program and everything nested in it, outermost first.
    public List<TrackedProgram> Tree(long id) => Get(id) is { } p ? [p, .. Children(id).SelectMany(c => Tree(c.Id))] : [];

    public TrackedProgram Save(TrackedProgram p)
    {
        (string, object?)[] a = [("$i", p.Id == 0 ? null : p.Id), ("$p", p.ParentId), ("$k", (int)p.Kind), ("$n", p.Name), ("$f", p.Folder), ("$b", p.AddedBy),
            ("$t", T(p.InstalledAt)), ("$s", p.Installer), ("$uk", p.UninstallKey), ("$uc", p.UninstallCommand), ("$c", p.Complete), ("$o", p.Old)];
        lock (gate)
        {
            if (p.Id != 0) Run("UPDATE program SET parent=$p,kind=$k,name=$n,folder=$f,addedBy=$b,at=$t,installer=$s,ukey=$uk,ucmd=$uc,complete=$c,old=$o WHERE id=$i", a);
            else p.Id = Query("INSERT INTO program VALUES($i,$p,$k,$n,$f,$b,$t,$s,$uk,$uc,$c,$o) RETURNING id", r => r.GetInt64(0), a)[0];
            folders = null;
        }
        return p;
    }

    /// Puts a removed program back under its own number. Does nothing if it is there.
    public void Bring(TrackedProgram p)
    {
        lock (gate)
        {
            if (Get(p.Id) != null) return;
            Run("INSERT INTO program(id,parent,kind,name,folder,addedBy,at,installer,ukey,ucmd,complete,old) VALUES($i,NULL,0,'','','','','','','',1,0)", ("$i", p.Id));
            if (p.ParentId is { } up && Get(up) == null) p.ParentId = null;
            Save(p);
        }
    }
    public void Forget(long id) { lock (gate) { Run("DELETE FROM program WHERE id=$i", ("$i", id)); folders = null; } }

    /// The program whose folder holds this path. The deepest folder wins, so a mod beats its game.
    public TrackedProgram? OwnerOfFolder(string path)
    {
        List<TrackedProgram> l;
        lock (gate) l = folders ??= Programs().Where(p => p.Folder != "" && !p.Old).OrderByDescending(p => p.Folder.Length).ToList();
        return l.FirstOrDefault(p => WinPath.IsUnder(path, p.Folder) || WinPath.Same(path, p.Folder)) is { } hit ? Get(hit.Id) : null;
    }
    public TrackedProgram? OwnerOfExe(string exe)
    {
        var o = Owners(exe);
        return OwnerOfFolder(exe) is { } f && (o.Count == 0 || o.Contains(f.Id)) ? f : o.Count > 0 ? Get(o[0]) : null;
    }

    // ---- items

    static Item ReadItem(SqliteDataReader r) => new((ItemKind)r.GetInt32(0), r.GetString(1), (Origin)r.GetInt32(2), r.GetString(3), T(r.GetString(4)), r.GetBoolean(5));
    const string ItemCols = "kind,path,origin,addedBy,at,before";

    /// The first record of a path wins, so an update never changes who added it. Only a guess is replaced, by proof.
    public void Add(long program, IEnumerable<Item> items)
    {
        lock (gate)
        {
            using var t = db.BeginTransaction();
            using var c = Cmd("""
                INSERT INTO item SELECT $p,$k,$a,$o,$b,$t,$r WHERE EXISTS(SELECT 1 FROM program WHERE id=$p)
                ON CONFLICT(program,path) DO UPDATE SET origin=excluded.origin,addedBy=excluded.addedBy,before=excluded.before WHERE item.origin=4 AND excluded.origin=0
                """, [("$p", program), ("$k", 0), ("$a", ""), ("$o", 0), ("$b", ""), ("$t", ""), ("$r", false)], t);
            foreach (var x in items)
            {
                (c.Parameters["$k"].Value, c.Parameters["$a"].Value, c.Parameters["$o"].Value) = ((int)x.Kind, x.Path, (int)x.Origin);
                (c.Parameters["$b"].Value, c.Parameters["$t"].Value, c.Parameters["$r"].Value) = (x.AddedBy, T(x.At), x.Before);
                c.ExecuteNonQuery();
            }
            t.Commit();
        }
    }
    public List<Item> Items(long program) => Query($"SELECT {ItemCols} FROM item WHERE program=$i ORDER BY path", ReadItem, ("$i", program));
    public int Count(long program) => Query("SELECT count(*) FROM item WHERE program=$i", r => r.GetInt32(0), ("$i", program))[0];
    public List<long> Owners(string path) => Query("SELECT i.program FROM item i JOIN program p ON p.id=i.program WHERE i.path=$p AND p.old=0", r => r.GetInt64(0), ("$p", WinPath.Norm(path)));

    /// Forgets paths that are gone from the PC. Returns the programs that had one.
    public List<long> RemovePaths(IEnumerable<string> paths)
    {
        lock (gate)
        {
            var hit = new HashSet<long>();
            using var t = db.BeginTransaction();
            using var c = Cmd("DELETE FROM item WHERE path=$p RETURNING program", [("$p", "")], t);
            foreach (var p in paths)
            {
                c.Parameters["$p"].Value = WinPath.Norm(p);
                using var r = c.ExecuteReader();
                while (r.Read()) hit.Add(r.GetInt64(0));
            }
            t.Commit();
            return [.. hit];
        }
    }

    /// Registry keys with something of another program below them, such as Google when there is Google\Drive.
    public HashSet<string> KeysAboveOthers(IReadOnlyCollection<long> mine)
    {
        var above = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var (id, path) in Query("SELECT i.program,i.path FROM item i JOIN program p ON p.id=i.program WHERE i.kind=$k AND p.old=0", r => (r.GetInt64(0), r.GetString(1)), ("$k", (int)ItemKind.Registry)))
            if (!mine.Contains(id)) for (var up = WinPath.Parent(path); up != null && above.Add(up);) up = WinPath.Parent(up);
        return above;
    }

    public List<(TrackedProgram Program, Item Item)> Find(string text)
    {
        var like = "%" + text.Replace("!", "!!").Replace("%", "!%").Replace("_", "!_") + "%";
        var programs = Programs().ToDictionary(p => p.Id);
        return Query($"SELECT {ItemCols},program FROM item WHERE path LIKE $q ESCAPE '!' ORDER BY path LIMIT 500", r => (Id: r.GetInt64(6), Item: ReadItem(r)), ("$q", like))
            .Where(x => programs.ContainsKey(x.Id)).Select(x => (programs[x.Id], x.Item)).ToList();
    }

    // ---- the rest

    public void Used(long program, DateTime at) => Run("INSERT INTO used SELECT $p,$t WHERE EXISTS(SELECT 1 FROM program WHERE id=$p) ON CONFLICT(program) DO UPDATE SET at=$t", ("$p", program), ("$t", T(at)));
    public Dictionary<long, DateTime> LastUsed() => Query("SELECT program,at FROM used", r => (r.GetInt64(0), T(r.GetString(1)))).ToDictionary(x => x.Item1, x => x.Item2);

    public void Alert(long? program, string who, ItemKind kind, string path, DateTime at) => Run("INSERT INTO alert(program,who,kind,path,at) VALUES((SELECT id FROM program WHERE id=$p),$w,$k,$a,$t)", ("$p", program), ("$w", who), ("$k", (int)kind), ("$a", path), ("$t", T(at)));
    public List<Alarm> Alerts() => Query("SELECT id,program,who,kind,path,at FROM alert WHERE seen=0 ORDER BY id DESC", r => new Alarm(r.GetInt64(0), r.IsDBNull(1) ? null : r.GetInt64(1), r.GetString(2), (ItemKind)r.GetInt32(3), r.GetString(4), T(r.GetString(5))));
    public void AlertSeen(long id) => Run("UPDATE alert SET seen=1 WHERE id=$i", ("$i", id));

    public void AddTraffic(string exe, DateTime at, long bytes) => Run("INSERT INTO net VALUES($e,$m,$b) ON CONFLICT(exe,month) DO UPDATE SET bytes=bytes+$b", ("$e", exe), ("$m", at.ToString("yyyy-MM")), ("$b", bytes));
    public List<(string Exe, long Bytes)> Traffic(DateTime month) => Query("SELECT exe,bytes FROM net WHERE month=$m", r => (r.GetString(0), r.GetInt64(1)), ("$m", month.ToString("yyyy-MM")));

    const string DownloadCols = "path,url,at,bytes,written";
    static (string Path, string Url, DateTime At, long Bytes, DateTime? Written) ReadDownload(SqliteDataReader r) => (r.GetString(0), r.GetString(1), T(r.GetString(2)), r.GetInt64(3), r.IsDBNull(4) ? null : T(r.GetString(4)));
    public void Download(string path, string url, DateTime at, long bytes, DateTime? written = null)
    {
        lock (gate)
        {
            Run("DELETE FROM place WHERE path=$p", ("$p", path));
            Run($"INSERT INTO download({DownloadCols}) VALUES($p,$u,$t,$b,$w) ON CONFLICT(path) DO UPDATE SET url=CASE WHEN $u='' AND at=$t THEN url ELSE $u END,at=$t,bytes=$b,written=$w", ("$p", path), ("$u", url), ("$t", T(at)), ("$b", bytes), ("$w", written is { } w ? T(w) : null));
        }
    }
    public List<(string Path, string Url, DateTime At, long Bytes, DateTime? Written)> Downloads() => Query($"SELECT {DownloadCols} FROM download ORDER BY at DESC LIMIT 500", ReadDownload);
    public (string Path, string Url, DateTime At, long Bytes, DateTime? Written)? DownloadAt(string path) => Query($"SELECT {DownloadCols} FROM download WHERE path=$p", ReadDownload, ("$p", path)) is [var d] ? d : null;
    public List<(string Path, string Url, DateTime At, long Bytes, DateTime? Written)> DownloadsOf(long bytes) => Query($"SELECT {DownloadCols} FROM download WHERE bytes=$b ORDER BY at DESC", ReadDownload, ("$b", bytes));
    /// Where copies of a download are, or where it was moved to.
    public void PlaceDownload(string download, string path) => Run("INSERT INTO place VALUES($p,$d) ON CONFLICT(path) DO UPDATE SET download=$d", ("$p", path), ("$d", download));
    public List<string> PlacesOf(string download) => Query("SELECT path FROM place WHERE download=$d ORDER BY path", r => r.GetString(0), ("$d", download));
    public ILookup<string, string> Places() => Query("SELECT download,path FROM place ORDER BY path", r => (r.GetString(0), r.GetString(1))).ToLookup(x => x.Item1, x => x.Item2, StringComparer.OrdinalIgnoreCase);
    public void MoveDownload(string from, string to) { lock (gate) { Run("DELETE FROM place WHERE path=$t", ("$t", to)); Run("UPDATE OR REPLACE download SET path=$t WHERE path=$f", ("$f", from), ("$t", to)); } }

    /// Saved setup files by content, so one that was swapped is never run as administrator.
    public void KeptInstaller(string hash, string file) => Run("INSERT INTO installer VALUES($f,$h) ON CONFLICT(file) DO UPDATE SET hash=$h", ("$f", file), ("$h", hash));
    public string? InstallerWith(string hash) => Query("SELECT file FROM installer WHERE hash=$h", r => r.GetString(0), ("$h", hash)).FirstOrDefault();
    public string? HashOf(string file) => Query("SELECT hash FROM installer WHERE file=$f", r => r.GetString(0), ("$f", file)).FirstOrDefault();
    public void ForgetInstaller(string file) => Run("DELETE FROM installer WHERE file=$f", ("$f", file));

    public string? Setting(string name) => Query("SELECT value FROM setting WHERE name=$n", r => r.GetString(0), ("$n", name)).FirstOrDefault();
    public void Set(string name, string value) => Run("INSERT INTO setting VALUES($n,$v) ON CONFLICT(name) DO UPDATE SET value=$v", ("$n", name), ("$v", value));

    public void Log(DateTime at, string program, string what) => Run("INSERT INTO history VALUES($t,$p,$w)", ("$t", T(at)), ("$p", program), ("$w", what));
    public List<(DateTime At, string Program, string What)> History(int max = 200) =>
        Query("SELECT * FROM history ORDER BY rowid DESC LIMIT $m", r => (T(r.GetString(0)), r.GetString(1), r.GetString(2)), ("$m", max));

    /// Copies what the first version recorded, for viewing only. False when there is nothing to copy or it was done before.
    public bool Import(string oldDb)
    {
        if (!File.Exists(oldDb) || Setting("imported") != null) return false;
        lock (gate)
        {
            try
            {
                Run("ATTACH $f AS was", ("$f", oldDb));
                try
                {
                    // Higher numbers than any of ours, then nested ones find their parent by the same shift.
                    Run("""
                        BEGIN;
                        CREATE TEMP TABLE shift AS SELECT coalesce((SELECT max(seq) FROM main.sqlite_sequence),0) AS n;
                        INSERT INTO main.program SELECT id+n,NULL,kind,name,folder,addedBy,at,installer,ukey,'',complete,1 FROM was.program,shift;
                        UPDATE main.program SET parent=(SELECT o.parent+n FROM was.program o,shift WHERE o.id+n=main.program.id) WHERE old=1;
                        INSERT OR IGNORE INTO main.item SELECT program+n,kind,path,4,addedBy,at,replaced FROM was.item,shift;
                        INSERT INTO main.history SELECT at,program,what FROM was.history ORDER BY rowid;
                        INSERT OR IGNORE INTO main.setting SELECT name,value FROM was.setting;
                        INSERT OR IGNORE INTO main.net SELECT exe,month,bytes FROM was.net;
                        INSERT OR IGNORE INTO main.download(path,url,at,bytes) SELECT path,url,at,bytes FROM was.download;
                        INSERT INTO main.setting VALUES('imported','yes');
                        DROP TABLE shift; COMMIT;
                        """);
                }
                catch (SqliteException) { try { Run("ROLLBACK"); } catch (SqliteException) { } return false; }
                finally { try { Run("DETACH was"); } catch (SqliteException) { } folders = null; }
            }
            catch (SqliteException) { return false; }
            return true;
        }
    }
}
