using System.Diagnostics;
using System.Text.Json;
using Footprint.Core;
using Footprint.Windows;

namespace Footprint.App;

/// Everything the pages can ask for. Each call gets JSON and returns something that becomes JSON.
sealed class Api(Store store, Remover remover, Func<Func<string?>, string?> onWindow, Action<object> send)
{
    readonly Dictionary<long, (int Count, long Bytes, DateTime At)> sizes = [];
    readonly Lock gate = new(), one = new();
    CancellationTokenSource? waiting;

    /// Why Footprint is not watching right now, or null when all is well.
    public string? Problem { get; set; } = "Starting";
    public string Folder => store.Setting("installers") ?? Data.DefaultInstallers;
    public string? KeepIn() => store.Setting("keep") == "no" ? null : Folder;

    public object? Call(string method, JsonElement a) => method switch
    {
        "state" => State(),
        "items" => Items(Program(a)),
        "find" => store.Find(a.GetProperty("q").GetString()!).Select(f => new { f.Program.Id, program = Trail(f.Program), item = Line(f.Item, null) }),
        "steam" => Nested.SteamId(Program(a), WindowsPc.Manifests) != null,
        "steamRemove" => Do(() => Process.Start("explorer.exe", "steam://uninstall/" + (Nested.SteamId(Program(a), WindowsPc.Manifests) ?? throw new InvalidOperationException("Steam no longer has this game")))?.Dispose()), // through Explorer, so Steam does not start as administrator
        "ownUninstall" => OwnUninstall(Removable(a)),
        "stopWaiting" => Do(() => waiting?.Cancel()),
        "plan" => remover.Plan(Removable(a).Id).Select(l => new { path = l.Item.Path, kind = l.Item.Kind.ToString(), origin = l.Item.Origin.ToString(), by = l.Item.AddedBy, keep = l.Lock, on = l.Tick, program = l.Program, bytes = Rules.OnDisk(l.Item) ? Size(l.Item.Path) : 0 }),
        "remove" => Remove(Removable(a), a.GetProperty("paths").EnumerateArray().Select(p => p.GetString()!).ToHashSet(StringComparer.OrdinalIgnoreCase)),
        "forget" => Do(() => store.Forget(Program(a).Id)),
        "backups" => remover.Backups(),
        "restore" => remover.Restore(a.GetProperty("folder").GetString()!),
        "deleteBackup" => Do(() => remover.DeleteBackup(a.GetProperty("folder").GetString()!)),
        "cleanScan" => Cleaner.Scan(),
        "clean" => Clean(a.GetProperty("ids").EnumerateArray().Select(i => i.GetString()!).ToList()),
        "startup" => StartupList.All(),
        "startupTurn" => Do(() => StartupList.Turn(a.GetProperty("id").GetString()!, a.GetProperty("on").GetBoolean())),
        "alertSeen" => Do(() => store.AlertSeen(a.GetProperty("id").GetInt64())),
        "alertFix" => FixAlert(a.GetProperty("id").GetInt64()),
        "installers" => Installers(),
        "reinstall" => Reinstall(a.GetProperty("file").GetString()!),
        "deleteInstaller" => Do(() => { var f = a.GetProperty("file").GetString()!; File.Delete(Inside(Folder, f)); store.ForgetInstaller(f); }),
        "keep" => Do(() => store.Set("keep", a.GetProperty("on").GetBoolean() ? "yes" : "no")),
        "pickInstallers" => Pick(),
        "pickDrive" => PickDrive(a.GetProperty("find").GetBoolean()),
        "driveOff" => Do(() => store.Set("drive", "")),
        "downloads" => Downloads(),
        "traffic" => Traffic(),
        "windows" => WindowsPage(a.GetProperty("part").GetString()!, a.TryGetProperty("dir", out var dir) ? dir.GetString() : null),
        "checkStart" => StartCheck(a.GetProperty("what").GetString()!, a.TryGetProperty("path", out var path) ? path.GetString() : null),
        "checkStop" => Do(() => checks.Stop(a.GetProperty("what").GetString()!)),
        "show" => Do(() => ShowInExplorer(a.GetProperty("path").GetString()!)),
        _ => throw new InvalidOperationException("Unknown request")
    };

    static object? Do(Action f) { f(); return true; }
    static void Open(string what) => Process.Start(new ProcessStartInfo(what) { UseShellExecute = true })?.Dispose();
    TrackedProgram Program(JsonElement a) => store.Get(a.GetProperty("id").GetInt64()) ?? throw new InvalidOperationException("This program is no longer listed");
    TrackedProgram Removable(JsonElement a) => Program(a) is { Old: false } p ? p : throw new InvalidOperationException("The old Footprint recorded this one, and could mix programs up. Remove it in Windows Settings.");
    string Trail(TrackedProgram p) => p.ParentId is { } up && store.Get(up) is { } q ? Trail(q) + " > " + p.Name : p.Name;

    object State()
    {
        var (used, now) = (store.LastUsed(), DateTime.UtcNow);
        windows.Forget();
        return new
        {
            problem = Problem,
            programs = store.Programs().Select(p =>
            {
                var items = store.Items(p.Id);
                return new
                {
                    p.Id, p.ParentId, kind = p.Kind.ToString(), p.Name, p.Folder, p.AddedBy, at = p.InstalledAt, p.Complete, p.Old, count = items.Count, bytes = Bytes(p.Id, items, now),
                    used = used.TryGetValue(p.Id, out var u) ? u : (DateTime?)null, origins = items.GroupBy(i => i.Origin).ToDictionary(g => g.Key.ToString(), g => g.Count())
                };
            }).ToList(),
            alerts = store.Alerts().Select(x => new { x.Id, program = x.Who, programId = x.Program, kind = x.Kind.ToString(), name = WinPath.Name(x.Path), x.At }),
            history = store.History(30).Select(h => new { h.At, h.Program, h.What })
        };
    }

    /// Adding up thousands of files takes a moment, so sizes are kept for ten minutes.
    long Bytes(long id, List<Item> items, DateTime now)
    {
        lock (gate) if (sizes.TryGetValue(id, out var s) && s.Count == items.Count && now - s.At < TimeSpan.FromMinutes(10)) return s.Bytes;
        var b = items.Where(Rules.OnDisk).Sum(i => Size(i.Path));
        lock (gate) sizes[id] = (items.Count, b, now);
        return b;
    }
    static long Size(string path) { try { var f = new FileInfo(path); return f.Exists ? f.Length : 0; } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return 0; } }

    static object Line(Item i, string? keep) => new { path = i.Path, kind = i.Kind.ToString(), origin = i.Origin.ToString(), by = i.AddedBy, at = i.At, keep };
    object Items(TrackedProgram p) => store.Items(p.Id).Select(i => Line(i, Rules.Lock(i, p, store.Owners(i.Path).Any(o => o != p.Id))));

    // ---- removal

    object OwnUninstall(TrackedProgram p)
    {
        using var stop = new CancellationTokenSource();
        waiting = stop;
        try { return OwnUninstaller.Run(p, stop.Token); } finally { waiting = null; }
    }

    object Remove(TrackedProgram p, HashSet<string> paths)
    {
        if (!one.TryEnter()) throw new InvalidOperationException("Another removal is still going");
        try
        {
            if (Nested.SteamId(p, WindowsPc.Manifests) != null) throw new InvalidOperationException("Steam still has this game. Remove it in Steam first.");
            var told = DateTime.MinValue;
            return remover.Remove(p.Id, paths, (done, all) =>
            {
                if (done < all && DateTime.UtcNow - told < TimeSpan.FromMilliseconds(200)) return;
                told = DateTime.UtcNow;
                send(new { ev = "progress", done, all });
            });
        }
        finally { one.Exit(); }
    }

    object Clean(List<string> ids)
    {
        var (freed, problems) = Cleaner.Clean(ids);
        store.Log(DateTime.UtcNow, "Cleanup", $"{ids.Count - problems.Count} places cleaned");
        return new { freed, problems };
    }

    object FixAlert(long id)
    {
        var x = store.Alerts().FirstOrDefault(q => q.Id == id) ?? throw new InvalidOperationException("This alert was dealt with already");
        if (x.Kind == ItemKind.Startup) StartupList.Turn(StartupList.IdOf(x.Path) ?? throw new InvalidOperationException("This startup entry is gone"), false);
        else if (x.Kind == ItemKind.Service) WindowsItems.SetServiceManual(x.Path);
        else WindowsItems.DisableTask(x.Path);
        store.AlertSeen(id);
        return true;
    }

    // ---- saved installers

    static string Inside(string dir, string name) => name is not ("" or "." or "..") && name == Path.GetFileName(name) ? Path.Combine(dir, name) : throw new InvalidOperationException("Unusual name");

    object Installers()
    {
        var owners = store.Programs().Where(p => p.Installer != "").GroupBy(p => Path.GetFileName(p.Installer), StringComparer.OrdinalIgnoreCase).ToDictionary(g => g.Key, g => g.First(), StringComparer.OrdinalIgnoreCase);
        var drive = store.Setting("drive") is { Length: > 0 } d ? d : null;
        var dir = new DirectoryInfo(Folder);
        return new
        {
            folder = Folder, keep = KeepIn() != null, drive, driveGone = drive != null && !Directory.Exists(drive),
            files = !dir.Exists ? [] : dir.GetFiles().Where(IsSetup).OrderByDescending(f => f.CreationTimeUtc).Select(f => new { file = f.Name, bytes = f.Length, at = f.CreationTimeUtc, program = owners.GetValueOrDefault(f.Name)?.Name, ours = store.HashOf(f.Name) != null, backedUp = drive != null && File.Exists(Path.Combine(drive, f.Name)) }).ToList()
        };
    }
    static bool IsSetup(FileInfo f) => f.Extension.ToLowerInvariant() is ".exe" or ".msi";

    /// Runs as administrator without Windows asking, so only a file that is still exactly the one Footprint saved.
    object Reinstall(string name)
    {
        var file = Inside(Folder, name);
        if (store.HashOf(name) is not { } hash) throw new InvalidOperationException("Footprint did not save this file itself. Open it from File Explorer if you trust it.");
        // Checked and started as a copy that only administrators can touch, so it can't be swapped in between.
        Directory.CreateDirectory(Data.Run);
        foreach (var old in Directory.GetFiles(Data.Run)) try { File.Delete(old); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { } // still running
        var copy = Path.Combine(Data.Run, name);
        if (!File.Exists(copy)) File.Copy(file, copy);
        if (WindowsPc.HashFile(copy) != hash) { File.Delete(copy); throw new InvalidOperationException("This file changed since Footprint saved it, so it was not started. Download it again."); }
        Open(copy);
        return true;
    }

    string? Pick()
    {
        var f = onWindow(() => { using var d = new FolderBrowserDialog { InitialDirectory = Folder, UseDescriptionForTitle = true, Description = "Choose a folder for saved installers" }; return d.ShowDialog() == DialogResult.OK ? d.SelectedPath : null; });
        if (f != null) store.Set("installers", f);
        return f;
    }

    /// Google Drive for desktop syncs whatever is put in its folder, so no Google password is needed here.
    object? PickDrive(bool find)
    {
        var f = find ? DriveFolder() : onWindow(() => { using var d = new FolderBrowserDialog { UseDescriptionForTitle = true, Description = "Choose your Google Drive folder" }; return d.ShowDialog() == DialogResult.OK ? d.SelectedPath : null; });
        if (f == null) return null;
        f = Path.Combine(f, "Installers");
        Directory.CreateDirectory(f);
        store.Set("drive", f);
        BackUpInstallers();
        return f;
    }
    static string? DriveFolder()
    {
        string[] names = ["My Drive", "Mon Drive"];
        var roots = DriveInfo.GetDrives().Where(d => d.IsReady).Select(d => d.RootDirectory.FullName).Append(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile));
        return roots.SelectMany(r => names.Select(n => Path.Combine(r, n))).FirstOrDefault(Directory.Exists);
    }
    public void BackUpInstallers()
    {
        if (store.Setting("drive") is not { Length: > 0 } to || !Directory.Exists(to) || !Directory.Exists(Folder)) return;
        lock (sizes)
            foreach (var f in new DirectoryInfo(Folder).GetFiles().Where(IsSetup))
                try { if (new FileInfo(Path.Combine(to, f.Name)) is var t && (!t.Exists || t.Length != f.Length)) f.CopyTo(t.FullName, true); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
    }

    // ---- downloads and internet

    public DownloadList Saved { get; } = WindowsPc.DownloadList(store);
    object Downloads()
    {
        var dir = new DirectoryInfo(WindowsPc.Downloads);
        if (dir.Exists) foreach (var f in dir.GetFiles().Where(f => f.Name != "desktop.ini" && !Rules.HalfDownloaded(f.Name)).OrderBy(f => f.CreationTimeUtc)) Saved.Arrived(f.FullName);
        return Saved.All().Select(d => new { file = Path.GetFileName(d.Places.FirstOrDefault() ?? d.Path), site = Uri.TryCreate(d.Url, UriKind.Absolute, out var u) ? u.Host : "", d.At, d.Bytes, d.Places, d.Away, moved = d.Places.Count > 0 && !WinPath.Same(d.Places[0], d.Path) });
    }

    object Traffic() => store.Traffic(DateTime.Now).GroupBy(t => store.OwnerOfExe(t.Exe)?.Name ?? (WinPath.IsUnder(t.Exe, @"C:\Windows") ? "Windows" : WinPath.Name(t.Exe)))
        .Select(g => new { name = g.Key, bytes = g.Sum(x => x.Bytes) }).OrderByDescending(x => x.bytes).Take(50);

    // ---- Windows itself, only for looking

    readonly WindowsParts windows = new();
    readonly SecurityCheck checks = new(store);

    object WindowsPage(string part, string? dir)
    {
        if (part == "check") return new { jobs = checks.Jobs };
        if (part != "files") return new { rows = WindowsParts.List(part) };
        var (v, busy) = windows.Folder(dir);
        return new { v.Dir, v.Up, v.Bytes, v.Files, v.Rows, v.More, busy };
    }

    object? StartCheck(string what, string? path)
    {
        if (what == "file" && path == null && (path = onWindow(() => { using var d = new OpenFileDialog { Title = "Choose a file for Microsoft Defender to scan", DereferenceLinks = true }; return d.ShowDialog() == DialogResult.OK ? d.FileName : null; })) == null) return null;
        checks.Start(what, path);
        return true;
    }

    static void ShowInExplorer(string path)
    {
        if (path.Contains('"')) throw new InvalidOperationException("Unusual path");
        if (Directory.Exists(path)) Process.Start(new ProcessStartInfo("explorer.exe", $"\"{path.TrimEnd('\\')}\""))?.Dispose();
        else if (File.Exists(path)) Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{path}\""))?.Dispose();
        else if (WinPath.Parent(path) is { } d && Directory.Exists(d)) Process.Start(new ProcessStartInfo("explorer.exe", $"\"{d}\""))?.Dispose();
        else throw new InvalidOperationException("This file is no longer there");
    }
}
