namespace Footprint.Core;

/// Turns raw Windows events (process started, file created...) into "program X added Y", and notes how sure that is.
/// One thread feeds it. It never touches the PC itself: everything goes through IPc.
public sealed class Engine(Store store, IPc pc)
{
    enum How { Made, Renamed, FolderMoved }
    sealed record Seen(How How, bool Doubt);

    /// One setup being watched, from its start until it and its helpers are quiet.
    sealed class Session
    {
        public required string Setup;
        public Task<string?> Kept = Task.FromResult<string?>(null);
        public DateTime Start, Last;
        public bool Lost, Msi;
        public readonly HashSet<int> Live = [];
        public readonly Dictionary<string, Seen> Files = new(StringComparer.OrdinalIgnoreCase);
    }
    /// Service: the Windows Installer service or one of its helpers, which works for whichever setup asked.
    sealed record Proc(int Parent, string Exe, Session? Session, bool Service);
    sealed record Loose(string Exe, DateTime At);

    static readonly TimeSpan Quiet = TimeSpan.FromSeconds(8), Settle = TimeSpan.FromSeconds(2);
    readonly Dictionary<int, Proc> procs = [];
    readonly List<Session> sessions = [];
    readonly Dictionary<string, Loose> loose = new(StringComparer.OrdinalIgnoreCase); // made outside an install, looked at once they settle
    readonly HashSet<string> gone = new(StringComparer.OrdinalIgnoreCase);
    readonly Dictionary<long, DateTime> shrunk = []; // programs that lost files
    readonly List<Thing> waiting = []; // new system things that match none of the installs still open
    readonly Dictionary<string, string> steamApps = [];

    public event Action<string>? Notice;
    public event Action<string>? Downloaded;
    /// Folder with saved setup files. Anything started from it is a setup, whatever its name.
    public Func<string?> Installers { get; set; } = () => null;
    public bool Busy => sessions.Count > 0;

    // ---- events

    /// A process that was already running when we started.
    public void Seed(int pid, int parent, string exe) => procs[pid] = new(parent, WinPath.Norm(exe), null, IsService(exe, parent));

    public void Started(int pid, int parent, string exe, DateTime t)
    {
        exe = WinPath.Norm(exe);
        var up = procs.GetValueOrDefault(parent);
        var service = IsService(exe, parent);
        Session? s = null;
        if (up?.Session is { } mine) s = Rules.Joins(exe, mine.Setup, mine.Files.ContainsKey(exe)) ? mine : null;
        else if (!service && (Rules.IsInstaller(exe) || (Installers() is { } kept && WinPath.IsUnder(exe, kept))))
        {
            s = new Session { Setup = exe, Start = t, Last = t };
            sessions.Add(s);
            Notice?.Invoke($"Install started: {WinPath.Name(exe)}");
            // Copying a big setup must not hold up the events that follow.
            if ((up != null && Rules.ByHand(up.Exe)) || (Rules.WorthKeeping(exe) && (up == null || store.OwnerOfExe(up.Exe) == null))) s.Kept = Task.Run(() => pc.KeepInstaller(exe, pid));
        }
        if (s != null) { s.Live.Add(pid); s.Last = t; s.Msi |= Rules.IsMsi(exe); }
        procs[pid] = new(parent, exe, s, service);
        if (s == null && up != null && !IsManager(up.Exe) && store.OwnerOfExe(exe) is { } p) store.Used(p.Id, t);
    }

    static bool IsManager(string exe) => WinPath.Name(exe).ToLowerInvariant() is "services.exe" or "svchost.exe";
    bool IsService(string exe, int parent) => procs.GetValueOrDefault(parent) is { } up && (up.Service || (Rules.IsMsi(exe) && IsManager(up.Exe)));

    public void Stopped(int pid, DateTime t)
    {
        if (!procs.Remove(pid, out var p) || p.Session == null) return;
        p.Session.Live.Remove(pid);
        p.Session.Last = t;
    }

    public void EventsLost() { foreach (var s in sessions) s.Lost = true; }
    public void Created(int pid, string path, DateTime t) => Wrote(pid, path, t, How.Made);
    public void Renamed(int pid, string to, DateTime t)
    {
        to = WinPath.Norm(to);
        // Windows reports a moved folder once, not every file in it.
        if (!Ignored(to) && !pc.FileExists(to) && pc.FolderExists(to)) foreach (var f in pc.FilesUnder(to)) Wrote(pid, f, t, How.FolderMoved);
        else Wrote(pid, to, t, How.Renamed);
    }
    public void Deleted(string path)
    {
        path = WinPath.Norm(path);
        foreach (var s in sessions) s.Files.Remove(path);
        loose.Remove(path);
        if (!Ignored(path)) gone.Add(path);
    }

    static bool Ignored(string path) => path.Length < 4 || path[1] != ':' || Rules.IsNoise(path);

    void Wrote(int pid, string path, DateTime t, How how)
    {
        path = WinPath.Norm(path);
        if (Ignored(path) || procs.GetValueOrDefault(pid) is not { } p) return;
        var (s, doubt) = (p.Session, false);
        if (p.Service)
        {
            // The service can only have been asked by a setup that uses it. With two of those, it's a guess.
            var askers = sessions.Where(x => x.Msi).ToList();
            if (askers.Count == 0) askers = sessions;
            (s, doubt) = (askers.LastOrDefault(), askers.Count > 1);
        }
        if (s == null) { loose.TryAdd(path, new(p.Exe, t)); return; }
        if (!s.Files.TryGetValue(path, out var was) || was.How == How.Renamed) s.Files[path] = new(how, doubt);
        s.Last = t;
    }

    // ---- time

    /// Call every second or so.
    public void Tick(DateTime now)
    {
        foreach (var s in sessions.Where(s => s.Live.Count == 0 && now - s.Last >= Quiet).ToList()) { sessions.Remove(s); Finish(s, now); }
        Settled(now - Settle);
        if (gone.Count > 0 && !Busy)
        {
            foreach (var id in store.RemovePaths(gone.Where(g => !pc.FileExists(g)))) shrunk[id] = now;
            gone.Clear();
        }
        foreach (var id in shrunk.Where(x => now - x.Value >= Quiet).Select(x => x.Key).ToList()) { shrunk.Remove(id); Tidy(id, now); }
    }

    /// Saves everything now, because Footprint stops. An install that was still going is marked as incomplete.
    public void Close(DateTime now)
    {
        foreach (var s in sessions.ToList()) { sessions.Remove(s); s.Lost |= s.Live.Count > 0; Finish(s, now); }
        Settled(DateTime.MaxValue);
    }

    /// Finds what disappeared while Footprint was not running.
    public void Prune(DateTime now)
    {
        foreach (var p in store.Programs())
        {
            foreach (var x in store.Items(p.Id)) if (Rules.OnDisk(x) && !pc.FileExists(x.Path) && pc.DriveReady(x.Path)) gone.Add(x.Path);
            shrunk[p.Id] = now;
        }
    }

    /// Forgets keys and services that are gone too, and the program when nothing is left of it.
    void Tidy(long id, DateTime now)
    {
        if (store.Get(id) is not { } p) return;
        store.RemovePaths(store.Items(id).Where(x => !Rules.OnDisk(x) && !pc.Exists(x)).Select(x => x.Path));
        if (store.Count(id) > 0 || store.Children(id).Count > 0) return;
        store.Forget(id);
        store.Log(now, p.Name, "Gone, nothing left behind");
        Notice?.Invoke($"Gone: {p.Name}");
        if (p.ParentId is { } up) Tidy(up, now);
    }

    // ---- an install is done

    /// What an install can be recognised by.
    (string Folder, List<string> Exes, HashSet<string> Words) Marks(Session s, string? name = null)
    {
        var files = s.Files.Keys.Where(f => !Rules.IsTemp(f)).ToList();
        var main = Identity.MainFolder(files);
        // Windows Installer packages carry their name in the .msi file.
        var setup = WinPath.Name(Rules.IsMsi(s.Setup) ? (s.Kept.IsCompletedSuccessfully ? s.Kept.Result : null) ?? "" : s.Setup);
        return (main, files.Where(f => WinPath.Ext(f) is ".exe" or ".dll" or ".sys").Take(2000).ToList(), Identity.Words(main, files, name, Identity.Friendly(pc.ProductName(s.Setup)), setup.Contains('.') ? setup[..setup.LastIndexOf('.')] : setup));
    }

    static int Covers(UninstallEntry e, IEnumerable<string> files) => Identity.FolderOf(e) is { Length: > 0 } f ? files.Count(x => WinPath.IsUnder(x, f)) : 0;

    void Finish(Session s, DateTime now)
    {
        string? kept = null;
        try { kept = s.Kept.GetAwaiter().GetResult(); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
        var files = s.Files.Where(f => !Rules.IsTemp(f.Key) && pc.FileExists(f.Key)).ToDictionary(f => f.Key, f => f.Value, StringComparer.OrdinalIgnoreCase);
        var fresh = waiting.Concat(pc.NewSince()).DistinctBy(x => (x.Kind, x.Path.ToLowerInvariant())).ToList();
        waiting.Clear();
        pc.Rebase();
        var early = fresh.Where(x => x.At < s.Start.AddSeconds(-5) && !sessions.Any(o => x.At >= o.Start)).ToList();
        fresh = fresh.Except(early).ToList();
        if (early.Count > 0) Sort(early, now);

        var entries = pc.UninstallEntries().Where(e => e.Name != "").ToList();
        var marks = Marks(s);
        var others = sessions.Select(o => (Session: o, Marks: Marks(o))).ToList();
        int Claim(UninstallEntry e, IEnumerable<string> f, HashSet<string> w) => Covers(e, f) * 10 + (Identity.Words("", [], e.Name).Overlaps(w) ? 1 : 0);

        // Uninstall entries that this install made.
        var mine = new List<(UninstallEntry Entry, int Score)>();
        foreach (var e in entries.Where(e => fresh.Any(x => WinPath.Same(x.Path, e.Key))))
        {
            var score = Claim(e, files.Keys, marks.Words);
            var best = others.Count == 0 ? -1 : others.Max(o => Claim(e, o.Session.Files.Keys, o.Marks.Words));
            if (others.Count == 0 || score > best) mine.Add((e, score));
        }
        var primary = mine.Where(m => !Rules.IsRuntime(m.Entry.Name)).OrderByDescending(m => m.Score).Select(m => m.Entry).FirstOrDefault();
        var extras = mine.Select(m => m.Entry).Where(e => e != primary).ToList();

        // Bundled programs take their own files with them.
        var parts = extras.Select(e => (Entry: e, Folder: Identity.FolderOf(e), Files: new List<string>())).ToList();
        var rest = new List<string>();
        foreach (var f in files.Keys)
        {
            var part = parts.Where(p => p.Folder != "" && WinPath.IsUnder(f, p.Folder) && !(primary != null && WinPath.IsUnder(Identity.FolderOf(primary) + @"\x", p.Folder))).OrderByDescending(p => p.Folder.Length).FirstOrDefault();
            if (part.Entry != null) part.Files.Add(f); else rest.Add(f);
        }
        var main = primary != null && Identity.FolderOf(primary) is { Length: > 0 } said && rest.Any(f => WinPath.IsUnder(f, said)) && Identity.MainFolder(rest) is var found
            ? (found != "" && WinPath.IsUnder(said, found) ? found : said) : Identity.MainFolder(rest);
        // An update often writes no new entry: the one it had already tells the name.
        var before = primary == null && main != "" ? entries.FirstOrDefault(e => !Rules.IsRuntime(e.Name) && WinPath.Same(Identity.FolderOf(e), main)) : null;

        // System things: proof when they point at this install or carry its name, and at nobody else better.
        var words = Identity.Words(main, rest, (primary ?? before)?.Name).Union(marks.Words).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var proven = new List<Thing>();
        var unsure = new List<Thing>();
        foreach (var x in fresh)
        {
            if (entries.FirstOrDefault(e => WinPath.Same(e.Key, x.Path)) is { } own)
            {
                if (own == primary) proven.Add(x); else if (!extras.Contains(own)) waiting.Add(x);
                continue;
            }
            var score = Identity.Mentions(x, main, marks.Exes, words);
            var best = others.Count == 0 ? 0 : others.Max(o => Identity.Mentions(x, o.Marks.Folder, o.Marks.Exes, o.Marks.Words));
            if (score > best) proven.Add(x);
            else if (best > score || (others.Count > 0 && score == 0)) waiting.Add(x);
            else unsure.Add(x);
        }
        if (files.Count == 0 && proven.Count == 0 && extras.Count == 0)
        {
            if (unsure.Count > 0) Sort(unsure, now);
            Notice?.Invoke($"{WinPath.Name(s.Setup)} closed without installing anything");
            return;
        }

        var setupName = WinPath.Name(s.Setup);
        Item File(string f)
        {
            var (how, doubt) = files[f];
            var old = how != How.FolderMoved && pc.CreatedUtc(f) < s.Start.AddMinutes(-1);
            return new(Rules.KindOf(f), f, doubt || (old && how == How.Made) ? Origin.Unsure : Origin.Setup, setupName, s.Start, old && how == How.Renamed);
        }

        var known = store.Programs().Where(k => k is { ParentId: null, Old: false }).ToList();
        var p = Known(known, primary, main, entries);
        var update = p != null;
        p ??= new TrackedProgram { InstalledAt = s.Start, AddedBy = "You", Complete = before == null };
        var entry = primary ?? before;
        if (entry != null) p.Name = entry.Name;
        else if (!update) p.Name = Identity.Friendly(pc.ProductName(s.Setup)) ?? (main != "" ? WinPath.Name(main) : setupName);
        if (main != "") p.Folder = main;
        if (entry != null) (p.UninstallKey, p.UninstallCommand) = (entry.Key, entry.Command);
        p.Installer = kept ?? s.Setup;
        p.Complete &= !s.Lost;
        store.Save(p);

        var plain = Nest(rest.Select(File));
        plain.AddRange(proven.Select(x => new Item(x.Kind, x.Path, Origin.Setup, setupName, s.Start)));
        plain.AddRange(unsure.Select(x => new Item(x.Kind, x.Path, Origin.Unsure, setupName, s.Start)));
        store.Add(p.Id, plain);
        foreach (var x in proven.Concat(unsure).Where(x => x.Kind is ItemKind.Service or ItemKind.Startup or ItemKind.Task)) store.Alert(p.Id, p.Name, x.Kind, x.Path, now);

        foreach (var (e, folder, own) in parts)
        {
            var q = Known(known, e, folder, entries) ?? new TrackedProgram { InstalledAt = s.Start, AddedBy = p.Name };
            (q.Name, q.UninstallKey, q.UninstallCommand) = (e.Name, e.Key, e.Command);
            if (folder != "") q.Folder = folder;
            store.Save(q);
            store.Add(q.Id, own.Select(File).Append(new(ItemKind.Registry, e.Key, Origin.Setup, setupName, s.Start)));
            store.Log(now, q.Name, $"Came with {p.Name}");
        }
        store.Log(now, p.Name, $"{(update ? "Updated" : "Installed")}, {plain.Count} things added");
        Notice?.Invoke($"{(update ? "Updated" : "Installed")}: {p.Name}, {plain.Count} things added");
    }

    /// The program this install updates, or null when it is a new one. A shared folder alone never makes two programs one.
    static TrackedProgram? Known(List<TrackedProgram> known, UninstallEntry? e, string folder, List<UninstallEntry> entries)
    {
        bool Same(TrackedProgram k) => folder != "" && k.Folder != "" && WinPath.Same(k.Folder, folder);
        if (e == null) return known.FirstOrDefault(Same) ?? (folder == "" ? null : known.Where(k => k.Folder != "" && WinPath.IsUnder(folder, k.Folder)).MaxBy(k => k.Folder.Length));
        return known.FirstOrDefault(k => k.UninstallKey != "" && WinPath.Same(k.UninstallKey, e.Key))
            ?? known.FirstOrDefault(k => k.UninstallKey != "" && Rules.PlainName(k.Name) == Rules.PlainName(e.Name) && (Same(k) || !entries.Any(x => WinPath.Same(x.Key, k.UninstallKey))))
            ?? known.FirstOrDefault(k => k.UninstallKey == "" && Same(k));
    }

    // ---- things that appear outside an install

    /// Compares the registry, services, startup and tasks now and then. Many programs add these when they first run.
    public void Background(DateTime now)
    {
        if (Busy) return;
        var l = waiting.Concat(pc.NewSince()).ToList();
        waiting.Clear();
        pc.Rebase();
        Sort(l, now);
    }

    void Sort(List<Thing> l, DateTime now)
    {
        if (l.Count == 0) return;
        var programs = store.Programs().Where(p => p is { Old: false, ParentId: null }).Select(p => (Program: p, Words: Identity.Words(p.Folder, [], p.Name))).ToList();
        foreach (var x in l)
        {
            var exe = Identity.ProgramIn(x.Text);
            var p = (exe != null ? store.OwnerOfExe(exe) : null) ?? (x.Kind == ItemKind.Registry ? programs.FirstOrDefault(q => WinPath.Same(q.Program.UninstallKey, x.Path) || Identity.Mentions(x, q.Program.Folder, [], q.Words) > 0).Program : null);
            if (p != null) store.Add(p.Id, [new(x.Kind, x.Path, Origin.Program, p.Name, now)]);
            if (x.Kind is not (ItemKind.Service or ItemKind.Startup or ItemKind.Task)) continue;
            var windows = exe == null || WinPath.IsUnder(exe, @"C:\Windows") || x.Path.StartsWith(@"\Microsoft\", StringComparison.OrdinalIgnoreCase);
            if (p != null || !windows) store.Alert(p?.Id, p?.Name ?? WinPath.Name(exe!), x.Kind, x.Path, now);
        }
    }

    void Settled(DateTime until)
    {
        var done = loose.Where(x => x.Value.At <= until).ToList();
        if (done.Count == 0) return;
        foreach (var (path, _) in done) loose.Remove(path);
        var owners = new Dictionary<string, TrackedProgram?>(StringComparer.OrdinalIgnoreCase);
        TrackedProgram? Maker(string exe) => owners.TryGetValue(exe, out var m) ? m : owners[exe] = store.OwnerOfExe(exe);

        var items = new List<Item>();
        var makers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var (path, w) in done)
        {
            if (Rules.IsTemp(path) || !pc.FileExists(path)) continue;
            if (pc.InDownloads(path) && WinPath.Ext(path) is not (".crdownload" or ".part" or ".partial" or ".tmp" or ".opdownload")) Downloaded?.Invoke(path);
            var by = Rules.ByHand(w.Exe) ? "You" : Maker(w.Exe)?.Name ?? (Rules.IsLauncher(w.Exe) ? WinPath.Name(w.Exe)[..^4] : WinPath.Name(w.Exe));
            items.Add(new(Rules.KindOf(path), path, by == "You" ? Origin.You : Origin.Other, by, w.At));
            makers[path] = w.Exe;
        }
        // Inside a game, mod or addon: its launcher put it there, or the game wrote it itself.
        Origin Who(Item x, TrackedProgram host) => x.Origin == Origin.You ? Origin.You : Rules.IsLauncher(makers[x.Path]) ? Origin.Setup : host.Folder != "" && WinPath.IsUnder(makers[x.Path], host.Folder) ? Origin.Program : Origin.Other;
        var lost = Nest(items, Who);

        foreach (var g in lost.Select(Place).Where(x => x.Owner != null).GroupBy(x => x.Owner!.Id)) store.Add(g.Key, g.Select(x => x.Item));

        (TrackedProgram? Owner, Item Item) Place(Item x)
        {
            var (owner, maker) = (store.OwnerOfFolder(x.Path), Maker(makers[x.Path]));
            if (x.Origin == Origin.You) return (owner, x);
            if (owner != null) return (owner, x with { Origin = maker?.Id == owner.Id ? Origin.Program : Origin.Other });
            // Elsewhere only the places programs keep their own things. A document you saved is yours, not the editor's.
            return (maker != null && Rules.AppPlace(x.Path, maker.Folder) ? maker : null, x with { Origin = Origin.Program });
        }
    }

    // ---- games, mods and addons

    /// Files things under the game, mod or addon they are in. Returns the ones that are in none.
    List<Item> Nest(IEnumerable<Item> items, Func<Item, TrackedProgram, Origin>? who = null)
    {
        var plain = new List<Item>();
        var filed = new Dictionary<long, List<Item>>();
        var cache = new Dictionary<string, TrackedProgram>(StringComparer.OrdinalIgnoreCase);
        foreach (var x in items)
        {
            var chain = Nested.Of(x.Path, id => GameFolder(x.Path, id));
            if (chain.Count == 0) { plain.Add(x); continue; }
            if (!cache.TryGetValue(chain[^1].Folder, out var home)) cache[chain[^1].Folder] = home = Home(chain, x);
            if (!filed.TryGetValue(home.Id, out var l)) filed[home.Id] = l = [];
            l.Add(who == null ? x : x with { Origin = who(x, home) });
        }
        foreach (var (id, l) in filed) store.Add(id, l);
        return plain;
    }

    TrackedProgram Home(List<Nest> chain, Item x)
    {
        TrackedProgram? host = null;
        foreach (var n in chain)
        {
            host ??= store.OwnerOfFolder(n.HostFolder) ?? SteamItself(n) ?? store.Save(new TrackedProgram { Name = WinPath.Name(n.HostFolder), Folder = n.HostFolder, InstalledAt = x.At, AddedBy = "Before Footprint", Complete = false });
            var kids = store.Children(host.Id);
            var kid = kids.FirstOrDefault(k => WinPath.Same(k.Folder, n.Folder));
            // Addons often come as several folders: Details, Details_Options... Keep them together.
            if (kid == null && n.Kind == ProgramKind.Addon) kid = kids.FirstOrDefault(k => k.Kind == ProgramKind.Addon && WinPath.Same(WinPath.Parent(k.Folder)!, WinPath.Parent(n.Folder)!) && n.Folder.StartsWith(k.Folder + "_", StringComparison.OrdinalIgnoreCase));
            if (kid == null)
            {
                kid = store.Save(new TrackedProgram { ParentId = host.Id, Kind = n.Kind, Name = WinPath.Name(n.Folder), Folder = n.Folder, InstalledAt = x.At, AddedBy = x.AddedBy });
                store.Log(x.At, kid.Name, $"{n.Kind} added to {host.Name} by {x.AddedBy}");
                Notice?.Invoke($"{n.Kind} added to {host.Name} by {x.AddedBy}: {kid.Name}");
            }
            if (kid.Name == WinPath.Name(kid.Folder) && NameOf(kid) is { } better) { kid.Name = better; store.Save(kid); }
            host = kid;
        }
        return host!;
    }

    /// A Steam library on another drive still belongs to Steam.
    TrackedProgram? SteamItself(Nest n) => n.Kind == ProgramKind.Addon ? null : store.Programs().FirstOrDefault(p => p is { Old: false, ParentId: null } && p.Folder != "" && store.Owners(p.Folder + @"\steam.exe").Contains(p.Id));

    string? NameOf(TrackedProgram p)
    {
        if (p.Kind == ProgramKind.Addon)
            return new[] { "", "_Mainline", "_Vanilla", "_Classic", "-Classic", "-BCC" }.Select(v => pc.ReadText($@"{p.Folder}\{WinPath.Name(p.Folder)}{v}.toc")).OfType<string>().Select(Nested.TocTitle).FirstOrDefault(n => n != null);
        return p.Kind == ProgramKind.Game ? Manifests(p.Folder).FirstOrDefault(m => m.GetValueOrDefault("installdir", "").Equals(WinPath.Name(p.Folder), StringComparison.OrdinalIgnoreCase))?.GetValueOrDefault("name") : null;
    }

    IEnumerable<Dictionary<string, string>> Manifests(string path)
    {
        var i = path.IndexOf(@"\steamapps\", StringComparison.OrdinalIgnoreCase);
        return i < 0 ? [] : pc.SteamManifests(path[..(i + 10)]).Select(Nested.ParseAcf);
    }
    string? GameFolder(string path, string appId)
    {
        if (steamApps.TryGetValue(appId, out var g)) return g;
        var found = Manifests(path).FirstOrDefault(m => m.GetValueOrDefault("appid") == appId)?.GetValueOrDefault("installdir");
        return found == null ? null : steamApps[appId] = found;
    }
}
