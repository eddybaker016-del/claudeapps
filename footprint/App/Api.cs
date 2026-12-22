using System.Diagnostics;
using System.Text.Json;
using Footprint.Core;
using Footprint.Windows;

namespace Footprint.App;

/// Everything the pages can ask for. Each call gets JSON and returns something that becomes JSON.
sealed class Api(Store store, Remover remover, string backups, Func<Func<string?>, string?> onWindow)
{
    readonly Dictionary<long, (int Count, long Bytes, DateTime At)> sizes = [];
    readonly Lock gate = new();
    static readonly string me = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);

    public static string DefaultInstallers => Directory.Exists(@"D:\") && new DriveInfo("D").DriveType == DriveType.Fixed ? @"D:\Installers" : @"C:\Installers";
    public string Folder => store.Setting("installers") ?? DefaultInstallers;
    public string? KeepIn() => store.Setting("keep") == "no" ? null : Folder;

    public object? Call(string method, JsonElement a) => method switch
    {
        "state" => State(),
        "items" => Items(a.GetProperty("id").GetInt64()),
        "find" => store.Find(a.GetProperty("q").GetString()!).Select(f => new { f.Program.Id, program = Trail(f.Program), item = Line(f.Item) }),
        "ownUninstall" => OwnUninstaller.Run(Program(a)),
        "plan" => remover.Plan(Program(a).Id).Select(l => new { path = l.Item.Path, kind = l.Item.Kind.ToString(), by = l.Item.AddedBy, keep = l.Keep }),
        "remove" => Remove(Program(a), a.GetProperty("paths").EnumerateArray().Select(p => p.GetString()!).ToHashSet(StringComparer.OrdinalIgnoreCase)),
        "forget" => Do(() => store.Forget(Program(a).Id)),
        "backups" => Backups(),
        "restore" => remover.Restore(BackupFolder(a)),
        "deleteBackup" => Do(() => Directory.Delete(BackupFolder(a), true)),
        "cleanScan" => Cleaner.Scan(),
        "clean" => Clean(a.GetProperty("ids").EnumerateArray().Select(i => i.GetString()!).ToList()),
        "startup" => StartupList.All(),
        "startupTurn" => Do(() => StartupList.Turn(a.GetProperty("id").GetString()!, a.GetProperty("on").GetBoolean())),
        "alertSeen" => Do(() => store.AlertSeen(a.GetProperty("id").GetInt64())),
        "alertFix" => FixAlert(a.GetProperty("id").GetInt64()),
        "installers" => Installers(),
        "reinstall" => Do(() => Process.Start(new ProcessStartInfo(InstallerFile(a)) { UseShellExecute = true })?.Dispose()),
        "deleteInstaller" => Do(() => File.Delete(InstallerFile(a))),
        "keep" => Do(() => store.Set("keep", a.GetProperty("on").GetBoolean() ? "yes" : "no")),
        "pickInstallers" => Pick("installers", Folder),
        "pickDrive" => PickDrive(a.GetProperty("find").GetBoolean()),
        "driveOff" => Do(() => store.Set("drive", "")),
        "downloads" => Downloads(),
        "traffic" => Traffic(),
        "show" => Do(() => ShowInExplorer(a.GetProperty("path").GetString()!)),
        _ => throw new InvalidOperationException("Unknown request")
    };

    static object? Do(Action f) { f(); return true; }
    TrackedProgram Program(JsonElement a) => store.Get(a.GetProperty("id").GetInt64()) ?? throw new InvalidOperationException("This program is no longer listed");
    string Trail(TrackedProgram p) => p.ParentId is { } up && store.Get(up) is { } q ? Trail(q) + " > " + p.Name : p.Name;

    object State()
    {
        var all = store.Programs();
        var used = store.LastUsed();
        var now = DateTime.UtcNow;
        return new
        {
            programs = all.Select(p =>
            {
                var items = store.Items(p.Id);
                return new { p.Id, p.ParentId, kind = p.Kind.ToString(), p.Name, p.Folder, p.AddedBy, at = p.InstalledAt, p.Complete, count = items.Count, dlls = items.Count(i => i.Kind == ItemKind.Dll), bytes = Bytes(p.Id, items, now), used = used.TryGetValue(p.Id, out var u) ? u : (DateTime?)null };
            }).ToList(),
            alerts = store.Alerts().Select(x => new { x.Id, program = store.Get(x.Program)?.Name, programId = x.Program, kind = x.Kind.ToString(), name = WinPath.Name(x.Path), x.At }),
            history = store.History(30).Select(h => new { h.At, h.Program, h.What })
        };
    }

    /// Adding up thousands of files takes a moment, so sizes are kept for ten minutes.
    long Bytes(long id, List<Item> items, DateTime now)
    {
        lock (gate) if (sizes.TryGetValue(id, out var s) && s.Count == items.Count && now - s.At < TimeSpan.FromMinutes(10)) return s.Bytes;
        var b = items.Where(i => i.Kind is ItemKind.File or ItemKind.Dll).Sum(i => Size(i.Path));
        lock (gate) sizes[id] = (items.Count, b, now);
        return b;
    }
    static long Size(string path) { try { var f = new FileInfo(path); return f.Exists ? f.Length : 0; } catch (IOException) { return 0; } catch (UnauthorizedAccessException) { return 0; } }

    static object Line(Item i) => new { path = i.Path, kind = i.Kind.ToString(), by = i.AddedBy, at = i.At, was = i.Replaced };
    object Items(long id) => store.Items(id).Select(i => new { path = i.Path, kind = i.Kind.ToString(), by = i.AddedBy, at = i.At, was = i.Replaced, keep = Rules.Protect(i, store.Owners(i.Path).Count) });

    object Remove(TrackedProgram p, HashSet<string> paths)
    {
        var chosen = remover.Plan(p.Id).Where(l => l.Keep == null && paths.Contains(l.Item.Path)).Select(l => l.Item).ToList();
        if (chosen.Count == 0)
        {
            // Its own uninstaller took everything. Nothing to back up.
            if (remover.Plan(p.Id).Count == 0) { store.Forget(p.Id); store.Log(DateTime.UtcNow, p.Name, "Removed by its own uninstaller, nothing left behind"); }
            return new { count = 0, backup = (string?)null, failed = Array.Empty<string>() };
        }
        var (dir, failed) = remover.Remove(p.Id, chosen);
        return new { count = chosen.Count - failed.Count, backup = (string?)Path.GetFileName(dir), failed = failed.Select(f => $"{f.Item.Path}: {f.Why}") };
    }

    object Backups() => !Directory.Exists(backups) ? [] : new DirectoryInfo(backups).GetDirectories().OrderByDescending(d => d.Name).Select(d =>
    {
        var b = JsonSerializer.Deserialize<Backup>(File.ReadAllText(Path.Combine(d.FullName, "backup.json")))!;
        return new { folder = d.Name, b.Program.Name, b.At, count = b.Entries.Count, bytes = d.EnumerateFiles().Sum(f => f.Length) };
    }).ToList();
    string BackupFolder(JsonElement a) => Inside(backups, a.GetProperty("folder").GetString()!);
    string InstallerFile(JsonElement a) => Inside(Folder, a.GetProperty("file").GetString()!);
    static string Inside(string dir, string name) => name != "" && name == Path.GetFileName(name) && name is not (".." or ".") ? Path.Combine(dir, name) : throw new InvalidOperationException("Unusual name");

    object Clean(List<string> ids)
    {
        var (freed, problems) = Cleaner.Clean(ids);
        store.Log(DateTime.UtcNow, "Cleanup", $"{ids.Count - problems.Count} places cleaned");
        return new { freed, problems };
    }

    object FixAlert(long id)
    {
        var x = store.Alerts().First(q => q.Id == id);
        if (x.Kind == ItemKind.Startup) { if (StartupList.IdOf(x.Path) is { } s) StartupList.Turn(s, false); }
        else if (x.Kind == ItemKind.Service) WindowsItems.SetServiceManual(x.Path);
        else WindowsItems.DisableTask(x.Path);
        store.AlertSeen(id);
        return true;
    }

    object Installers()
    {
        var owners = store.Programs().Where(p => p.Installer != "").GroupBy(p => Path.GetFileName(p.Installer), StringComparer.OrdinalIgnoreCase).ToDictionary(g => g.Key, g => g.First(), StringComparer.OrdinalIgnoreCase);
        var drive = store.Setting("drive") is { Length: > 0 } d ? d : null;
        var dir = new DirectoryInfo(Folder);
        return new
        {
            folder = Folder, keep = KeepIn() != null, drive,
            files = !dir.Exists ? [] : dir.GetFiles().Where(f => f.Extension.ToLowerInvariant() is ".exe" or ".msi").OrderByDescending(f => f.CreationTimeUtc).Select(f => new { file = f.Name, bytes = f.Length, at = f.CreationTimeUtc, program = owners.GetValueOrDefault(f.Name)?.Name, backedUp = drive != null && File.Exists(Path.Combine(drive, f.Name)) }).ToList()
        };
    }

    string? Pick(string setting, string start)
    {
        var f = onWindow(() => { using var d = new FolderBrowserDialog { InitialDirectory = start, UseDescriptionForTitle = true, Description = "Choose a folder" }; return d.ShowDialog() == DialogResult.OK ? d.SelectedPath : null; });
        if (f != null) store.Set(setting, f);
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
        var roots = DriveInfo.GetDrives().Where(d => d.IsReady).Select(d => d.RootDirectory.FullName).Append(me);
        return roots.SelectMany(r => names.Select(n => Path.Combine(r, n))).FirstOrDefault(Directory.Exists);
    }
    public void BackUpInstallers()
    {
        if (store.Setting("drive") is not { Length: > 0 } to || !Directory.Exists(to) || !Directory.Exists(Folder)) return;
        foreach (var f in new DirectoryInfo(Folder).GetFiles().Where(f => f.Extension.ToLowerInvariant() is ".exe" or ".msi"))
            try { if (new FileInfo(Path.Combine(to, f.Name)) is var t && (!t.Exists || t.Length != f.Length)) f.CopyTo(t.FullName, true); } catch (IOException) { } catch (UnauthorizedAccessException) { }
    }

    object Downloads()
    {
        var dir = new DirectoryInfo(Path.Combine(me, "Downloads"));
        if (dir.Exists)
            foreach (var f in dir.GetFiles().Where(f => f.Name != "desktop.ini"))
            {
                // Browsers note the source next to each download, in a hidden part of the file.
                var url = "";
                try { url = File.ReadAllLines(f.FullName + ":Zone.Identifier").Where(l => l.StartsWith("HostUrl=") || l.StartsWith("ReferrerUrl=")).OrderByDescending(l => l.StartsWith("ReferrerUrl=")).FirstOrDefault() is { } l ? l[(l.IndexOf('=') + 1)..] : ""; } catch (IOException) { } catch (UnauthorizedAccessException) { }
                store.Download(f.FullName, url, f.CreationTimeUtc, f.Length);
            }
        return store.Downloads().Select(d => new { file = Path.GetFileName(d.Path), site = Uri.TryCreate(d.Url, UriKind.Absolute, out var u) ? u.Host : "", d.At, d.Bytes, there = File.Exists(d.Path), d.Path });
    }

    object Traffic() => store.Traffic(DateTime.UtcNow).GroupBy(t => store.OwnerOfExe(t.Exe)?.Name ?? (WinPath.IsUnder(t.Exe, @"C:\Windows") ? "Windows" : WinPath.Name(t.Exe)))
        .Select(g => new { name = g.Key, bytes = g.Sum(x => x.Bytes) }).OrderByDescending(x => x.bytes).Take(50);

    static void ShowInExplorer(string path)
    {
        if (File.Exists(path)) Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{path}\""))?.Dispose();
        else if (WinPath.Parent(path) is { } d && Directory.Exists(d)) Process.Start(new ProcessStartInfo("explorer.exe", $"\"{d}\""))?.Dispose();
        else throw new InvalidOperationException("This file is no longer there");
    }
}
