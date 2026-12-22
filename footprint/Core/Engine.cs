namespace Footprint.Core;

/// Turns raw Windows events (process started, file created...) into "program X added Y".
/// One thread feeds it. It never touches the disk itself: everything goes through ISystemProbe.
public sealed class Engine(Store store, ISystemProbe sys)
{
    sealed class Session
    {
        public required string Installer;
        public string? Kept;
        public DateTime Start, Last;
        public bool Lost, Msi;
        public readonly HashSet<int> Live = [];
        public readonly Dictionary<string, bool> Files = new(StringComparer.OrdinalIgnoreCase); // path, true when it arrived by a rename
    }
    sealed record Proc(int Parent, string Exe, Session? Session);

    readonly Dictionary<int, Proc> procs = [];
    readonly List<Session> sessions = [];
    readonly Dictionary<string, string?> steamApps = [];
    static readonly TimeSpan Quiet = TimeSpan.FromSeconds(8);
    const string Msi = "msiexec.exe";

    public event Action<string>? Notice;
    /// Folder with saved setup files. Anything started from it is a setup, whatever its name.
    public Func<string?> Installers { get; set; } = () => null;
    public bool Busy => sessions.Count > 0;

    /// Processes that were already running when we started.
    public void Seed(int pid, int parent, string exe) => procs[pid] = new(parent, WinPath.Norm(exe), null);

    public void Started(int pid, int parent, string exe, DateTime t)
    {
        exe = WinPath.Norm(exe);
        var up = procs.GetValueOrDefault(parent)?.Session;
        Session? s = null;
        if (Rules.IsUninstaller(exe)) { }
        else if (up != null)
        {
            // "Run now" at the end of a setup starts the program itself: it is not part of the install.
            if (!up.Files.ContainsKey(exe) || Rules.IsInstaller(exe) || WinPath.Has(exe, @"\Temp\")) s = up;
        }
        else if (IsMsi(exe) && sessions.LastOrDefault() is { } running) s = running; // the Windows Installer service working for a setup
        else if ((Rules.IsInstaller(exe) || (Installers() is { } kept && WinPath.IsUnder(exe, kept))) && !IsMsiService(exe, parent))
        {
            s = new Session { Installer = exe, Start = t, Last = t };
            sessions.Add(s);
            Notice?.Invoke($"Install started: {WinPath.Name(exe)}");
            s.Kept = sys.KeepInstaller(exe, pid);
        }
        if (s != null) { s.Live.Add(pid); s.Last = t; s.Msi |= IsMsi(exe); }
        procs[pid] = new(parent, exe, s);
        if (s == null && store.OwnerOfExe(exe) is { } p) store.Used(p.Id, t);
    }

    static bool IsMsi(string exe) => WinPath.Name(exe).Equals(Msi, StringComparison.OrdinalIgnoreCase);
    bool IsMsiService(string exe, int parent) => IsMsi(exe) && WinPath.Name(procs.GetValueOrDefault(parent)?.Exe ?? "").Equals("services.exe", StringComparison.OrdinalIgnoreCase);

    public void Stopped(int pid, DateTime t)
    {
        if (!procs.Remove(pid, out var p) || p.Session == null) return;
        p.Session.Live.Remove(pid);
        p.Session.Last = t;
    }

    public void EventsLost() { foreach (var s in sessions) s.Lost = true; }

    public void Created(int pid, string path, DateTime t) => Wrote(pid, path, t, false);
    public void Renamed(int pid, string newPath, DateTime t) => Wrote(pid, newPath, t, true);
    public void Deleted(string path)
    {
        foreach (var s in sessions) s.Files.Remove(WinPath.Norm(path));
        pending.RemoveAll(x => WinPath.Same(x.Path, path));
        if (path.Length > 3 && path[1] == ':' && !Rules.IsNoise(path)) gone.Add(WinPath.Norm(path));
    }

    // Files made outside an install, saved in batches. Checked on disk first because many are short-lived.
    readonly List<(string Path, string By, string Exe, DateTime At, bool Renamed)> pending = [];

    readonly HashSet<string> gone = new(StringComparer.OrdinalIgnoreCase);

    /// Forgets files that were deleted, and programs that have nothing left.
    void DropGone(DateTime now)
    {
        foreach (var path in gone.Where(g => !sys.FileExists(g)))
        {
            var owners = store.Owners(path);
            if (owners.Count == 0) continue;
            store.RemovePath(path);
            foreach (var p in owners.Select(store.Get).OfType<TrackedProgram>().Where(p => store.Items(p.Id).Count == 0 && store.Children(p.Id).Count == 0))
            {
                store.Forget(p.Id);
                store.Log(now, p.Name, "Gone, nothing left behind");
            }
        }
        gone.Clear();
    }

    void Wrote(int pid, string path, DateTime t, bool renamed)
    {
        path = WinPath.Norm(path);
        if (path.Length < 4 || path[1] != ':' || Rules.IsNoise(path)) return;
        var p = procs.GetValueOrDefault(pid);
        var s = p?.Session;
        if (s == null && p != null && IsMsi(p.Exe)) s = sessions.LastOrDefault(x => x.Msi);
        if (s != null)
        {
            if (!s.Files.TryGetValue(path, out var r) || r) s.Files[path] = renamed;
            s.Last = t;
            return;
        }
        if (p != null) pending.Add((path, "", p.Exe, t, renamed));
    }

    /// Call every second or so.
    public void Tick(DateTime now)
    {
        foreach (var s in sessions.Where(s => s.Live.Count == 0 && now - s.Last >= Quiet).ToList()) { sessions.Remove(s); Finish(s, now); }
        if (pending.Count > 0 && now - pending[^1].At >= TimeSpan.FromSeconds(2)) Flush();
        if (gone.Count > 0 && !Busy) DropGone(now);
    }

    void Finish(Session s, DateTime now)
    {
        var files = s.Files.Where(f => sys.FileExists(f.Key) && !IsTemp(f.Key))
            .Select(f => new Item(Rules.KindOf(f.Key), f.Key, WinPath.Name(s.Installer), s.Start, f.Value && sys.CreatedUtc(f.Key) < s.Start.AddMinutes(-1))).ToList();
        var extra = sys.NewSince();
        var known = store.Programs();
        var entry = sys.UninstallEntries().Where(e => e.Name != "").FirstOrDefault(e => extra.Any(x => WinPath.Same(x.Path, e.Key) || WinPath.IsUnder(x.Path, e.Key)));
        sys.Rebase();
        if (files.Count == 0 && extra.Count == 0) { Notice?.Invoke($"{WinPath.Name(s.Installer)} closed without installing anything"); return; }

        var folder = entry?.Folder is { Length: > 3 } f0 ? WinPath.Norm(f0) : MainFolder(files);
        // Same uninstall key or same folder: this is an update, not a new program.
        var p = known.FirstOrDefault(k => k.ParentId == null && ((entry != null && k.UninstallKey != "" && WinPath.Same(k.UninstallKey, entry.Key)) || (folder != "" && k.Folder != "" && WinPath.Same(k.Folder, folder))));
        var update = p != null;
        p ??= new TrackedProgram { InstalledAt = s.Start, AddedBy = "You" };
        if (!update) p.Name = entry?.Name ?? sys.ProductName(s.Installer) ?? WinPath.Name(s.Installer);
        if (folder != "") p.Folder = folder;
        if (entry != null) (p.UninstallKey, p.UninstallCommand) = (entry.Key, entry.Command);
        p.Installer = s.Kept ?? s.Installer;
        p.Complete &= !s.Lost;
        store.Save(p);
        var plain = new List<Item>();
        foreach (var x in files) if (!Place(x)) plain.Add(x);
        plain.AddRange(extra.Select(x => new Item(x.Kind, x.Path, WinPath.Name(s.Installer), s.Start)));
        store.Add(p.Id, plain);
        // The first install's service or startup entry is worth a look, and so is one that an update sneaks in.
        foreach (var x in extra.Where(x => x.Kind is ItemKind.Service or ItemKind.Startup or ItemKind.Task)) store.Alert(p.Id, x.Kind, x.Path, now);
        store.Log(now, p.Name, $"{(update ? "Updated" : "Installed")}, {plain.Count} things added");
        Notice?.Invoke($"{(update ? "Updated" : "Installed")}: {p.Name}, {plain.Count} things added");
    }

    static bool IsTemp(string p) => WinPath.Has(p, @"\AppData\Local\Temp\") || WinPath.IsUnder(p, @"C:\Windows\Installer\");

    /// The folder in Program Files, AppData or a drive root that got the most files.
    static string MainFolder(List<Item> files)
    {
        string Root(string p)
        {
            var s = p.Split('\\');
            var keep = s.Length > 1 && s[1].StartsWith("Program Files", StringComparison.OrdinalIgnoreCase) ? 3
                : s.Length > 5 && s[1].Equals("Users", StringComparison.OrdinalIgnoreCase) && s[3].Equals("AppData", StringComparison.OrdinalIgnoreCase) ? (s[5].Equals("Programs", StringComparison.OrdinalIgnoreCase) ? 7 : 6)
                : s.Length > 1 && s[1].ToLowerInvariant() is "windows" or "users" or "programdata" ? 0 : 2;
            return keep == 0 || s.Length <= keep ? "" : string.Join('\\', s[..keep]);
        }
        return files.Select(f => Root(f.Path)).Where(r => r != "").GroupBy(r => r, StringComparer.OrdinalIgnoreCase).MaxBy(g => g.Count())?.Key ?? "";
    }

    void Flush()
    {
        var batch = pending.ToList();
        pending.Clear();
        foreach (var g in batch.GroupBy(x => x.Path, StringComparer.OrdinalIgnoreCase))
        {
            var x = g.First();
            if (IsTemp(x.Path) || !sys.FileExists(x.Path)) continue;
            var maker = store.OwnerOfExe(x.Exe);
            var by = maker?.Name ?? (ByHand(x.Exe) ? "You" : WinPath.Name(x.Exe));
            var item = new Item(Rules.KindOf(x.Path), x.Path, by, x.At, x.Renamed && sys.CreatedUtc(x.Path) < x.At.AddMinutes(-1));
            if (Place(item)) continue;
            // In another program's folder it belongs there, whoever made it. Elsewhere it belongs to the program that made it.
            var owner = store.OwnerOfFolder(x.Path) ?? maker;
            if (owner != null) store.Add(owner.Id, [item]);
        }
    }

    static bool ByHand(string exe) => WinPath.Name(exe).ToLowerInvariant() is "explorer.exe" or "7zfm.exe" or "7zg.exe" or "winrar.exe" or "cmd.exe" or "powershell.exe" or "pwsh.exe" or "robocopy.exe" or "xcopy.exe";

    /// Files a game, mod or addon under its host. False when the file is not in one.
    bool Place(Item x)
    {
        var chain = Nested.Of(x.Path, id => GameFolder(x.Path, id));
        if (chain.Count == 0) return false;
        TrackedProgram? host = null;
        foreach (var n in chain)
        {
            host ??= store.OwnerOfFolder(n.HostFolder) ?? store.Save(new TrackedProgram { Name = WinPath.Name(n.HostFolder), Folder = n.HostFolder, InstalledAt = x.At, AddedBy = "Before Footprint", Complete = false });
            var kids = store.Children(host.Id);
            var kid = kids.FirstOrDefault(k => WinPath.Same(k.Folder, n.Folder));
            // Addons often come as several folders: Details, Details_Options... Keep them together.
            if (kid == null && n.Kind == ProgramKind.Addon) kid = kids.FirstOrDefault(k => k.Kind == ProgramKind.Addon && WinPath.Same(WinPath.Parent(k.Folder)!, WinPath.Parent(n.Folder)!) && n.Folder.StartsWith(k.Folder + "_", StringComparison.OrdinalIgnoreCase));
            if (kid == null)
            {
                kid = store.Save(new TrackedProgram { ParentId = host.Id, Kind = n.Kind, Name = WinPath.Name(n.Folder), Folder = n.Folder, InstalledAt = x.At, AddedBy = x.AddedBy });
                store.Log(x.At, WinPath.Name(n.Folder), $"{n.Kind} added to {host.Name} by {x.AddedBy}");
                Notice?.Invoke($"{n.Kind} added to {host.Name} by {x.AddedBy}: {kid.Name}");
            }
            if (kid.Name == WinPath.Name(kid.Folder) && NameOf(kid) is { } better) { kid.Name = better; store.Save(kid); }
            host = kid;
        }
        store.Add(host!.Id, [x]);
        return true;
    }

    string? NameOf(TrackedProgram p)
    {
        if (p.Kind == ProgramKind.Addon)
            return new[] { "", "_Mainline", "_Vanilla", "_Classic", "-Classic", "-BCC" }.Select(v => sys.ReadText($@"{p.Folder}\{WinPath.Name(p.Folder)}{v}.toc")).OfType<string>().Select(Nested.TocTitle).FirstOrDefault(n => n != null);
        if (p.Kind == ProgramKind.Game) return Manifests(p.Folder).FirstOrDefault(m => m.GetValueOrDefault("installdir", "").Equals(WinPath.Name(p.Folder), StringComparison.OrdinalIgnoreCase))?.GetValueOrDefault("name");
        return null;
    }

    /// Set by the Windows side: the text of every appmanifest_*.acf in a steamapps folder.
    public Func<string, IEnumerable<string>> SteamManifests { get; set; } = _ => [];
    IEnumerable<Dictionary<string, string>> Manifests(string path)
    {
        var i = path.IndexOf(@"\steamapps\", StringComparison.OrdinalIgnoreCase);
        return i < 0 ? [] : SteamManifests(path[..(i + 10)]).Select(Nested.ParseAcf);
    }
    string? GameFolder(string path, string appId)
    {
        if (steamApps.TryGetValue(appId, out var g) && g != null) return g;
        return steamApps[appId] = Manifests(path).FirstOrDefault(m => m.GetValueOrDefault("appid") == appId)?.GetValueOrDefault("installdir");
    }
}
