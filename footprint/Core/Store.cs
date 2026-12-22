using Microsoft.Data.Sqlite;

namespace Footprint.Core;

/// Everything Footprint knows, in one SQLite file.
public sealed class Store : IDisposable
{
    readonly SqliteConnection db;
    readonly Lock gate = new();

    public Store(string file)
    {
        db = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = file, Pooling = false }.ToString());
        db.Open();
        Run("""
            PRAGMA journal_mode=WAL; PRAGMA busy_timeout=5000; PRAGMA foreign_keys=ON;
            CREATE TABLE IF NOT EXISTS program(id INTEGER PRIMARY KEY, parent INTEGER REFERENCES program(id) ON DELETE CASCADE,
              kind INT NOT NULL, name TEXT NOT NULL, folder TEXT NOT NULL COLLATE NOCASE, addedBy TEXT NOT NULL, at TEXT NOT NULL,
              installer TEXT NOT NULL, ukey TEXT NOT NULL COLLATE NOCASE, ucmd TEXT NOT NULL, complete INT NOT NULL);
            CREATE TABLE IF NOT EXISTS item(program INTEGER NOT NULL REFERENCES program(id) ON DELETE CASCADE, kind INT NOT NULL,
              path TEXT NOT NULL COLLATE NOCASE, addedBy TEXT NOT NULL, at TEXT NOT NULL, replaced INT NOT NULL, PRIMARY KEY(program, path)) WITHOUT ROWID;
            CREATE INDEX IF NOT EXISTS item_path ON item(path);
            CREATE TABLE IF NOT EXISTS history(at TEXT NOT NULL, program TEXT NOT NULL, what TEXT NOT NULL);
            """);
    }

    public void Dispose() => db.Dispose();

    SqliteCommand Cmd(string sql, (string, object?)[] a)
    {
        var c = db.CreateCommand();
        c.CommandText = sql;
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
    static DateTime T(string s) => DateTime.Parse(s, null, System.Globalization.DateTimeStyles.RoundtripKind);

    static TrackedProgram ReadProgram(SqliteDataReader r) => new()
    {
        Id = r.GetInt64(0), ParentId = r.IsDBNull(1) ? null : r.GetInt64(1), Kind = (ProgramKind)r.GetInt32(2), Name = r.GetString(3),
        Folder = r.GetString(4), AddedBy = r.GetString(5), InstalledAt = T(r.GetString(6)), Installer = r.GetString(7),
        UninstallKey = r.GetString(8), UninstallCommand = r.GetString(9), Complete = r.GetBoolean(10)
    };
    static Item ReadItem(SqliteDataReader r) => new((ItemKind)r.GetInt32(0), r.GetString(1), r.GetString(2), T(r.GetString(3)), r.GetBoolean(4));
    const string ItemCols = "kind,path,addedBy,at,replaced";

    public List<TrackedProgram> Programs() => Query("SELECT * FROM program ORDER BY name", ReadProgram);
    public TrackedProgram? Get(long id) => Query("SELECT * FROM program WHERE id=$i", ReadProgram, ("$i", id)).FirstOrDefault();
    public List<TrackedProgram> Children(long id) => Query("SELECT * FROM program WHERE parent=$i ORDER BY name", ReadProgram, ("$i", id));

    public TrackedProgram Save(TrackedProgram p)
    {
        (string, object?)[] a = [("$i", p.Id == 0 ? null : p.Id), ("$p", p.ParentId), ("$k", (int)p.Kind), ("$n", p.Name), ("$f", p.Folder), ("$b", p.AddedBy),
            ("$t", T(p.InstalledAt)), ("$s", p.Installer), ("$uk", p.UninstallKey), ("$uc", p.UninstallCommand), ("$c", p.Complete)];
        p.Id = Query("""
            INSERT INTO program VALUES($i,$p,$k,$n,$f,$b,$t,$s,$uk,$uc,$c)
            ON CONFLICT(id) DO UPDATE SET parent=$p,kind=$k,name=$n,folder=$f,addedBy=$b,at=$t,installer=$s,ukey=$uk,ucmd=$uc,complete=$c RETURNING id
            """, r => r.GetInt64(0), a)[0];
        return p;
    }
    public void Forget(long id) => Run("DELETE FROM program WHERE id=$i", ("$i", id));

    /// The first record of a path wins, so an update never changes who added a file or when.
    public void Add(long program, IEnumerable<Item> items)
    {
        lock (gate)
        {
            using var t = db.BeginTransaction();
            foreach (var x in items)
            {
                using var c = Cmd("INSERT OR IGNORE INTO item VALUES($p,$k,$a,$b,$t,$r)",
                    [("$p", program), ("$k", (int)x.Kind), ("$a", x.Path), ("$b", x.AddedBy), ("$t", T(x.At)), ("$r", x.Replaced)]);
                c.Transaction = t;
                c.ExecuteNonQuery();
            }
            t.Commit();
        }
    }
    public List<Item> Items(long program) => Query($"SELECT {ItemCols} FROM item WHERE program=$i ORDER BY path", ReadItem, ("$i", program));
    public void RemovePath(string path) => Run("DELETE FROM item WHERE path=$p", ("$p", WinPath.Norm(path)));
    public List<long> Owners(string path) => Query("SELECT program FROM item WHERE path=$p", r => r.GetInt64(0), ("$p", WinPath.Norm(path)));

    /// True when another program put something below this registry key, such as Google\Drive below Google.
    public bool OthersUnder(string key, HashSet<long> mine) =>
        Query("SELECT DISTINCT program FROM item WHERE kind=$k AND substr(path,1,length($p))=$p COLLATE NOCASE", r => r.GetInt64(0), ("$k", (int)ItemKind.Registry), ("$p", key + "\\")).Any(id => !mine.Contains(id));

    /// The program whose folder holds this path. The deepest folder wins, so a mod beats its game.
    public TrackedProgram? OwnerOfFolder(string path) =>
        Programs().Where(p => p.Folder != "" && (WinPath.IsUnder(path, p.Folder) || WinPath.Same(path, p.Folder))).MaxBy(p => p.Folder.Length);

    public TrackedProgram? OwnerOfExe(string exe)
    {
        var o = Owners(exe);
        return o.Count > 0 ? Get(o[0]) : OwnerOfFolder(exe);
    }

    public List<(TrackedProgram Program, Item Item)> Find(string text)
    {
        var like = "%" + text.Replace("!", "!!").Replace("%", "!%").Replace("_", "!_") + "%";
        return Query($"SELECT {ItemCols},program FROM item WHERE path LIKE $q ESCAPE '!' ORDER BY path LIMIT 500", r => (ReadItem(r), r.GetInt64(5)), ("$q", like))
            .Select(x => (Get(x.Item2)!, x.Item1)).ToList();
    }

    public void Log(DateTime at, string program, string what) => Run("INSERT INTO history VALUES($t,$p,$w)", ("$t", T(at)), ("$p", program), ("$w", what));
    public List<(DateTime At, string Program, string What)> History(int max = 200) =>
        Query("SELECT * FROM history ORDER BY rowid DESC LIMIT $m", r => (T(r.GetString(0)), r.GetString(1), r.GetString(2)), ("$m", max));
}
