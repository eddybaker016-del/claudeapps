namespace Footprint.Core;

/// Turns raw Windows events (process started, file created...) into "program X added Y", and notes how sure that is.
/// One thread feeds it. It never touches the PC itself: everything goes through IPc.
public sealed class Engine(Store store, IPc pc)
{
    enum How { Made, Renamed, FolderMoved }
    /// Doubt: two installs could have made it. Guess: the Windows Installer service made it while no open install was seen using that service.
    /// Again: it was deleted during the install and then made anew, so an older one may have been yours.
    sealed record Seen(How How, bool Doubt, bool Guess, bool Again);

    /// One setup being watched, from its start until it and its helpers are quiet.
    sealed class Session
    {
        public required string Setup;
        public Task<string?> Kept = Task.FromResult<string?>(null);
        public DateTime Start, Last;
        public bool Lost, Msi;
        public int Tries;
        public readonly HashSet<int> Live = [];
        public readonly HashSet<string> Had = new(StringComparer.OrdinalIgnoreCase);
        public readonly Dictionary<string, Seen> Files = new(StringComparer.OrdinalIgnoreCase);
    }
    /// Service: the Windows Installer service or one of its helpers, which works for whichever setup asked.
    sealed record Proc(int Parent, string Exe, Session? Session, bool Service);
    sealed record Loose(string Exe, DateTime At);

    static readonly TimeSpan Quiet = TimeSpan.FromSeconds(8), Settle = TimeSpan.FromSeconds(2), Tell = TimeSpan.FromMinutes(10);
    readonly Dictionary<int, Proc> procs = [];
    readonly List<Session> sessions = [];
    readonly Dictionary<string, Loose> loose = new(StringComparer.OrdinalIgnoreCase); // made outside an install, looked at once they settle
    readonly HashSet<string> gone = new(StringComparer.OrdinalIgnoreCase);
    readonly Dictionary<long, DateTime> shrunk = []; // programs that lost files
    readonly List<Thing> waiting = []; // new system things that match none of the installs still open
    List<Thing> taken = []; // what the install being saved right now took from the lists above
    readonly Dictionary<string, string> steamApps = [];
    DateTime told;

    public event Action<string>? Notice;
    public event Action<string>? Downloaded;
    /// A file you copied, moved or renamed yourself.
    public event Action<string>? Placed;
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

    /// Windows was too busy to tell everything. Open installs get a list that says it may have holes.
    public void EventsLost(DateTime now)
    {
        foreach (var s in sessions) s.Lost = true;
        if (now - told < Tell) return;
        told = now;
        store.Log(now, "Footprint", "Windows was too busy to report everything, so some files may be missing from the lists");
    }
    public void Created(int pid, string path, DateTime t) => Wrote(pid, path, t, How.Made);
    public void Renamed(int pid, string to, DateTime t)
    {
        to = WinPath.Norm(to);
        // Windows reports a moved folder once, not every file in it.
        if (!Ignored(to) && !pc.FileExists(to) && pc.FolderExists(to)) Moved(pid, to, t);
        else Wrote(pid, to, t, How.Renamed);
    }
    /// Setups unpack into a temporary folder and move that. Such files are as much their own as any. The others were there before.
    void Moved(int pid, string to, DateTime t)
    {
        var made = procs.GetValueOrDefault(pid)?.Session?.Files.Where(f => f.Value is { How: How.Made, Again: false }).ToLookup(f => WinPath.Name(f.Key), f => f.Key, StringComparer.OrdinalIgnoreCase);
        foreach (var f in pc.FilesUnder(to))
            Wrote(pid, f, t, made != null && made[WinPath.Name(f)].Any(m => m.EndsWith(f[to.Length..], StringComparison.OrdinalIgnoreCase) && !pc.FileExists(m)) ? How.Made : How.FolderMoved);
    }
    public void Deleted(string path)
    {
        path = WinPath.Norm(path);
        foreach (var s in sessions) if (!s.Files.Remove(path) && !Rules.IsTemp(path)) s.Had.Add(path);
        loose.Remove(path);
        if (!Ignored(path)) gone.Add(path);
    }

    static bool Ignored(string path) => path.Length < 4 || path[1] != ':' || Rules.IsNoise(path);

    void Wrote(int pid, string path, DateTime t, How how)
    {
        path = WinPath.Norm(path);
        if (Ignored(path) || procs.GetValueOrDefault(pid) is not { } p) return;
        var (s, doubt, guess) = (p.Session, false, false);
        if (p.Service)
        {
            // The service can only have been asked by a setup that uses it. With two of those, it's a guess.
            var askers = sessions.Where(x => x.Msi).ToList();
            if (askers.Count == 0) askers = sessions;
            (s, doubt) = (askers.LastOrDefault(), askers.Count > 1);
            guess = s is { Msi: false };
        }
        if (s == null) { loose.TryAdd(path, new(p.Exe, t)); return; }
        if (!s.Files.TryGetValue(path, out var was) || was.How == How.Renamed) s.Files[path] = new(how, doubt, guess, s.Had.Contains(path));
        s.Last = t;
    }

    // ---- time

    /// Call every second or so.
    public void Tick(DateTime now)
    {
        foreach (var s in sessions.Where(s => s.Live.Count == 0 && now - s.Last >= Quiet).ToList()) Save(s, now, false);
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
        foreach (var s in sessions.ToList()) { s.Lost |= s.Live.Count > 0; Save(s, now, true); }
        Settled(DateTime.MaxValue);
    }

    /// A failure, such as a busy disk, must not lose a whole install: it is tried again a few times.
    void Save(Session s, DateTime now, bool last)
    {
        sessions.Remove(s);
        try { Finish(s, now); }
        catch (Exception e)
        {
            waiting.AddRange(taken);
            if (!last && ++s.Tries < 5) { s.Last = now; sessions.Add(s); return; }
            var what = $"This install could not be recorded: {e.Message}";
            Notice?.Invoke($"{WinPath.Name(s.Setup)}: {what}");
            store.Log(now, WinPath.Name(s.Setup), what);
        }
        finally { taken = []; }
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

    /// Where setups normally put things. Files anywhere else need another sign that they are part of the program.
    static bool Usual(string f) => Rules.AppPlace(f, "") || WinPath.IsUnder(f, @"C:\Windows") || Rules.DesktopShortcut(f) || Nested.Of(f, _ => null).Count > 0;

    /// Leaves out what a downloaded program merely saved for you, such as D:\Family\film.mp4: elsewhere only folders
    /// that got programs, or that belong to a program already, count.
    List<string> Plausible(IEnumerable<string> files, IReadOnlyCollection<string> folders)
    {
        var l = files.Where(f => !Rules.IsTemp(f)).ToList();
        var tops = l.Where(f => WinPath.Ext(f) is ".exe" or ".dll" && !Usual(f)).Select(Identity.Top).Where(t => t != "").ToHashSet(StringComparer.OrdinalIgnoreCase);
        var ours = new Dictionary<string, bool>(StringComparer.OrdinalIgnoreCase);
        bool Ours(string dir) => ours.TryGetValue(dir, out var o) ? o : ours[dir] = store.OwnerOfFolder(dir) != null || folders.Any(d => WinPath.IsUnder(dir + @"\x", d));
        return l.Where(f => Usual(f) || tops.Contains(Identity.Top(f)) || Ours(WinPath.Parent(f)!)).ToList();
    }

    /// What an install can be recognised by.
    (string Folder, List<string> Exes, HashSet<string> Words) Marks(Session s, List<string> folders)
    {
        var files = Plausible(s.Files.Keys, folders);
        var main = Identity.MainFolder(files);
        // Windows Installer packages carry their name in the .msi file.
        var setup = WinPath.Name(Rules.IsMsi(s.Setup) ? (s.Kept.IsCompletedSuccessfully ? s.Kept.Result : null) ?? "" : s.Setup);
        return (main, files.Where(f => WinPath.Ext(f) is ".exe" or ".dll" or ".sys").Take(2000).ToList(), Identity.Words(main, files, setup.Contains('.') ? setup[..setup.LastIndexOf('.')] : setup, Identity.Friendly(pc.ProductName(s.Setup))));
    }

    /// How sure it is that an install made this uninstall entry. 0: nothing says so.
    static int Claim(UninstallEntry e, ICollection<string> files, HashSet<string> words, bool onlyMsi)
    {
        var covers = Identity.FolderOf(e) is { Length: > 0 } f ? files.Count(x => WinPath.IsUnder(x, f)) : 0;
        var made = new[] { e.Icon, e.Command }.Any(c => Identity.ProgramIn(c) is { } exe && files.Contains(exe));
        // Windows runs one MSI at a time, so its entry comes from the one install that uses MSI.
        var msi = onlyMsi && e.Command.Contains("msiexec", StringComparison.OrdinalIgnoreCase);
        return covers * 10 + (made ? 10 : 0) + (Identity.Names(e.Name).Overlaps(words) ? 1 : 0) + (msi ? 1 : 0);
    }

    void Finish(Session s, DateTime now)
    {
        string? kept = null;
        try { kept = s.Kept.GetAwaiter().GetResult(); } catch (Exception) { } // not having a copy of the setup is no reason to lose the install
        var fresh = waiting.Concat(pc.NewSince()).DistinctBy(x => (x.Kind, x.Path.ToLowerInvariant())).ToList();
        taken = fresh;
        waiting.Clear();
        pc.Rebase();
        var entries = pc.UninstallEntries().Where(e => e.Name != "").ToList();
        var early = fresh.Where(x => x.At < s.Start.AddSeconds(-5) && !sessions.Any(o => x.At >= o.Start)).ToList();
        fresh = fresh.Except(early).ToList();
        if (early.Count > 0) Sort(early, now);

        var folders = entries.Select(Identity.FolderOf).Where(f => f != "").Distinct(StringComparer.OrdinalIgnoreCase).ToList();
        var files = Plausible(s.Files.Keys.Where(pc.FileExists), folders).ToDictionary(f => f, f => s.Files[f], StringComparer.OrdinalIgnoreCase);
        var marks = Marks(s, folders);
        var others = sessions.Select(o => (Session: o, Marks: Marks(o, folders))).ToList();
        bool OnlyMsi(Session x) => x.Msi && (x == s || !s.Msi) && !others.Any(o => o.Session != x && o.Session.Msi);

        // Uninstall entries that this install made.
        var mine = new List<(UninstallEntry Entry, int Score)>();
        foreach (var e in entries.Where(e => fresh.Any(x => WinPath.Same(x.Path, e.Key))))
        {
            var score = Claim(e, files.Keys, marks.Words, OnlyMsi(s));
            var best = others.Count == 0 ? 0 : others.Max(o => Claim(e, o.Session.Files.Keys, o.Marks.Words, OnlyMsi(o.Session)));
            if (score > best || (others.Count == 0 && Rules.IsRuntime(e.Name))) mine.Add((e, score));
        }
        var ranked = mine.OrderByDescending(m => m.Score).Select(m => m.Entry).ToList();
        // A runtime only names an install that brought nothing else.
        var primary = ranked.FirstOrDefault(e => !Rules.IsRuntime(e.Name)) ?? (marks.Folder == "" ? ranked.FirstOrDefault() : null);
        var extras = ranked.Where(e => e != primary).ToList();

        // Bundled programs take their own files with them.
        var parts = extras.Select(e => (Entry: e, Folder: Identity.FolderOf(e), Own: Identity.ProgramIn(e.Command), Files: new List<string>())).ToList();
        var rest = new List<string>();
        foreach (var f in files.Keys)
        {
            var part = parts.Where(p => p.Folder != "" && WinPath.IsUnder(f, p.Folder) && !(primary != null && WinPath.IsUnder(Identity.FolderOf(primary) + @"\x", p.Folder))).OrderByDescending(p => p.Folder.Length).FirstOrDefault();
            if (part.Entry == null) part = parts.FirstOrDefault(p => p.Own != null && WinPath.Same(p.Own, f));
            if (part.Entry != null) part.Files.Add(f); else rest.Add(f);
        }
        var sure = Identity.MainFolder(rest.Where(f => !files[f].Guess));
        var found = sure != "" ? sure : Identity.MainFolder(rest);
        var said = primary == null ? "" : Identity.FolderOf(primary);
        var main = said != "" && rest.Any(f => WinPath.IsUnder(f, said)) && !(found != "" && WinPath.IsUnder(said, found)) ? said : found;
        rest.RemoveAll(f => !Usual(f) && (main == "" || !WinPath.IsUnder(f, main)));

        // Without a new entry it may update a program that is known already. In a folder that several share, its name decides.
        var known = store.Programs().Where(k => k is { ParentId: null, Old: false }).ToList();
        var sharing = main == "" ? [] : known.Where(k => k.Folder != "" && WinPath.IsUnder(main + @"\x", k.Folder)).GroupBy(k => k.Folder.Length).MaxBy(g => g.Key)?.ToList() ?? [];
        var called = sharing.Where(k => Identity.Names(k.Name).Overlaps(marks.Words)).ToList();
        var unclear = primary == null && sharing.Count > 1 && called.Count != 1;
        var here = primary != null || main == "" ? [] : entries.Where(e => !Rules.IsRuntime(e.Name) && WinPath.Same(Identity.FolderOf(e), main)).ToList();
        // An update often writes no new entry: the one it had already tells the name.
        var before = here.Count > 1 ? here.Where(e => Identity.Names(e.Name).Overlaps(marks.Words)).ToList() is [var one] ? one : null : here.FirstOrDefault();

        // System things: proof when they point at this install or carry its name, and at nobody else better.
        var words = Identity.Words(main, rest, "", (primary ?? before)?.Name).Union(marks.Words).ToHashSet();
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
        if (rest.Count == 0 && proven.Count == 0 && extras.Count == 0)
        {
            if (unsure.Count > 0) Sort(unsure, now);
            Notice?.Invoke($"{WinPath.Name(s.Setup)} closed without installing anything");
            return;
        }

        var p = primary != null ? Known(known, primary, main, entries) : called.Count == 1 ? called[0] : sharing.FirstOrDefault();
        var update = p != null;
        p ??= new TrackedProgram { InstalledAt = s.Start, AddedBy = "You", Complete = before == null };
        var entry = primary ?? (unclear ? null : before);
        if (entry != null) p.Name = entry.Name;
        else if (!update) p.Name = Identity.Friendly(pc.ProductName(s.Setup)) ?? (main != "" ? WinPath.Name(main) : WinPath.Name(s.Setup));
        // An update that only touches one folder inside the program does not make the program smaller.
        if (main != "" && (p.Folder == "" || WinPath.IsUnder(p.Folder, main) || (entry != null && WinPath.Same(Identity.FolderOf(entry), main)))) p.Folder = main;
        if (entry != null) (p.UninstallKey, p.UninstallCommand) = (entry.Key, entry.Command);
        if (!unclear) p.Installer = kept ?? s.Setup;
        p.Complete &= !s.Lost;

        var setupName = WinPath.Name(s.Setup);
        // Proof: the setup itself made it, in a place that is certainly the program's.
        Item File(string f, string folder, bool installed)
        {
            var x = files[f];
            var old = x.How != How.Made && pc.CreatedUtc(f) < s.Start.AddMinutes(-1);
            var inside = folder != "" && WinPath.IsUnder(f, folder);
            var doubt = x.Doubt || x.Again || unclear || (x.Guess && !(inside && (installed || sure != ""))) || !(installed || Usual(f));
            return new(Rules.KindOf(f), f, doubt ? Origin.Unsure : Origin.Setup, setupName, s.Start, old);
        }

        store.Save(p);
        var plain = Nest(rest.Select(f => File(f, main, entry != null || (update && !unclear))));
        plain.AddRange(proven.Select(x => new Item(x.Kind, x.Path, unclear ? Origin.Unsure : Origin.Setup, setupName, s.Start)));
        plain.AddRange(unsure.Select(x => new Item(x.Kind, x.Path, Origin.Unsure, setupName, s.Start)));
        store.Add(p.Id, plain);
        foreach (var x in proven) Alert(x, p, now);
        foreach (var x in unsure) Alert(x, null, now);

        foreach (var (e, folder, _, own) in parts)
        {
            var q = Known(known, e, folder, entries) ?? new TrackedProgram { InstalledAt = s.Start, AddedBy = p.Name };
            (q.Name, q.UninstallKey, q.UninstallCommand) = (e.Name, e.Key, e.Command);
            if (folder != "") q.Folder = folder;
            store.Save(q);
            store.Add(q.Id, own.Select(f => File(f, folder, true)).Append(new(ItemKind.Registry, e.Key, Origin.Setup, setupName, s.Start)));
            store.Log(now, q.Name, $"Came with {p.Name}");
        }
        store.Log(now, p.Name, $"{(update ? "Updated" : "Installed")}, {plain.Count} things added");
        Notice?.Invoke($"{(update ? "Updated" : "Installed")}: {p.Name}, {plain.Count} things added");
    }

    /// The program this uninstall entry is an update of, or null when it is a new one. A shared folder alone never makes two programs one.
    static TrackedProgram? Known(List<TrackedProgram> known, UninstallEntry e, string folder, List<UninstallEntry> entries)
    {
        bool Same(TrackedProgram k) => folder != "" && k.Folder != "" && WinPath.Same(k.Folder, folder);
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
        var programs = store.Programs().Where(p => p is { Old: false, ParentId: null }).Select(p => (Program: p, Words: Identity.Words(p.Folder, [], "", p.Name))).ToList();
        foreach (var x in l)
        {
            var exe = Identity.ProgramIn(x.Text);
            var p = (exe != null ? store.OwnerOfExe(exe) : null) ?? (x.Kind == ItemKind.Registry ? programs.FirstOrDefault(q => WinPath.Same(q.Program.UninstallKey, x.Path) || Identity.Mentions(x, q.Program.Folder, [], q.Words) > 0).Program : null);
            if (p != null) store.Add(p.Id, [new(x.Kind, x.Path, Origin.Program, p.Name, now)]);
            Alert(x, p, now);
        }
    }

    /// Tells about something new that runs by itself. Without a program it is named after what it starts, and Windows' own are left out.
    void Alert(Thing x, TrackedProgram? p, DateTime now)
    {
        if (x.Kind is not (ItemKind.Service or ItemKind.Startup or ItemKind.Task)) return;
        var exe = Identity.ProgramIn(x.Text);
        var windows = exe == null || WinPath.IsUnder(exe, @"C:\Windows") || x.Path.StartsWith(@"\Microsoft\", StringComparison.OrdinalIgnoreCase);
        if (p != null || !windows) store.Alert(p?.Id, p?.Name ?? WinPath.Name(exe!), x.Kind, x.Path, now);
    }

    void Settled(DateTime until)
    {
        // What a brand-new program writes waits until its install is saved and it has a name.
        var done = loose.Where(x => x.Value.At <= until && !sessions.Any(s => s.Files.ContainsKey(x.Value.Exe))).ToList();
        if (done.Count == 0) return;
        foreach (var (path, _) in done) loose.Remove(path);
        var owners = new Dictionary<string, TrackedProgram?>(StringComparer.OrdinalIgnoreCase);
        TrackedProgram? Maker(string exe) => owners.TryGetValue(exe, out var m) ? m : owners[exe] = store.OwnerOfExe(exe);

        var items = new List<Item>();
        var makers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var (path, w) in done)
        {
            if (Rules.IsTemp(path) || !pc.FileExists(path)) continue;
            if (!Rules.HalfDownloaded(path) && (pc.InDownloads(path) || (Rules.IsBrowser(w.Exe) && Rules.YourPlace(path)))) Downloaded?.Invoke(path);
            else if (Rules.ByHand(w.Exe)) Placed?.Invoke(path);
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
            if (owner != null && maker != null && WinPath.Same(maker.Folder, owner.Folder)) owner = maker; // two programs in one folder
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
