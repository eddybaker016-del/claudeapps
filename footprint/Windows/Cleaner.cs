using System.Diagnostics;
using System.Management;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using Footprint.Core;
using Microsoft.Data.Sqlite;
using Microsoft.Win32;

namespace Footprint.Windows;

public sealed record CleanItem(string Id, string Name, string Lose, bool Safe, bool On, long Bytes, long Count, string Unit, string[]? Where);
public sealed record Skipped(string Name, string Why);

/// Everything that can be cleaned. Safe: Windows and apps make it again by themselves. The rest has a cost, and Lose says which.
public static partial class Cleaner
{
    /// One place. Clean returns why it was skipped, or null.
    sealed record Spot(string Name, Func<long> Size, Func<string?> Clean);
    sealed record Item(string Id, string Name, string Lose, bool Safe, IReadOnlyList<Spot> Spots, string[]? Where = null, Func<long>? Count = null, string Unit = "entry");

    static readonly string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), roaming = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
        windows = Environment.GetFolderPath(Environment.SpecialFolder.Windows), data = Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), drive = Path.GetPathRoot(Environment.SystemDirectory)!;
    static readonly (string Name, string Exe, string Folder)[] chromes = [("Chrome", "chrome", @"Google\Chrome\User Data"), ("Edge", "msedge", @"Microsoft\Edge\User Data"), ("Brave", "brave", @"BraveSoftware\Brave-Browser\User Data")];
    static readonly string firefox = @"Mozilla\Firefox\Profiles";

    static List<Item> Items(StateFile state)
    {
        Files.LookEverywhere();
        // Someone may have pointed TEMP at a folder with real work in it.
        string[] temp = [.. new[] { Path.Combine(local, "Temp"), Path.GetTempPath(), Path.Combine(windows, "Temp") }.Select(WinPath.Norm).Where(t => WinPath.Has(t, @"\Temp\")).Distinct(StringComparer.OrdinalIgnoreCase)];
        string[] reports = [Path.Combine(data, @"Microsoft\Windows\WER\ReportArchive"), Path.Combine(data, @"Microsoft\Windows\WER\ReportQueue"), Path.Combine(local, @"Microsoft\Windows\WER\ReportArchive"), Path.Combine(local, @"Microsoft\Windows\WER\ReportQueue"), Path.Combine(local, "CrashDumps"), Path.Combine(windows, "Minidump"), Path.Combine(windows, "LiveKernelReports")];
        var dump = Path.Combine(windows, "MEMORY.DMP");
        var updates = Path.Combine(windows, @"SoftwareDistribution\Download");
        var (caches, places) = Caches();
        string old = drive + "Windows.old";
        string[] setup = [drive + "$Windows.~BT", drive + "$Windows.~WS"];
        var deleted = Bin(null).Count;
        return
        [
            new("temp", "Temporary files", "You lose nothing. Files newer than a day are left alone.", true, [.. temp.Select(t => new Spot("Temporary files", () => OldTemp(t).Sum(Files.Size), () => CleanTemp(t)))], temp),
            new("cache", "App and browser caches", "Pages and games may load slower the first time.", true, caches, places),
            new("wu", "Finished Windows Update downloads", "You lose nothing. Windows downloads again what it needs.", true, [new("Windows Update downloads", () => Files.Size(updates), () => Pending() ?? CleanUpdates(updates))], [updates]),
            new("wer", "Error reports and crash files", "Details that help explain an old crash.", true, [.. reports.Select(r => new Spot("Error reports", () => Files.Size(r), () => Wipe(r))), new("Crash file", () => Files.Size(dump), () => { Files.Delete([dump], windows); return null; })], [.. reports.Where(Directory.Exists), .. new[] { dump }.Where(File.Exists)]),

            new("old", "Windows.old", "You can’t go back to the Windows from before the last big upgrade. Old files still in it are gone too.", false, [new("Windows.old", () => Files.Size(old), () => Pending() ?? OldWindows("Previous Installations", old))], [old]),
            new("bt", "Leftover upgrade folders", "You can’t go back to the Windows from before the last big upgrade.", false, [new("Leftover upgrade folders", () => setup.Sum(Files.Size), () => Pending() ?? OldWindows("Temporary Setup Files", setup))], setup),
            new("restore", "Old restore points", "You can’t go back to those earlier dates. The newest one is kept.", false, [new("Old restore points", () => 0, CleanRestorePoints)], Count: () => Math.Max(0, RestorePoints().Count - 1), Unit: "restore point"),
            new("parts", "Old versions of Windows parts", "You may not be able to uninstall recent updates.", false, [new("Old versions of Windows parts", () => state.Read().OldParts, () => Pending() ?? CleanParts(state))]),
            new("bin", "Recycle Bin", deleted == 1 ? "The file in it is gone for good." : $"The {(deleted > 0 ? deleted.ToString("N0") + " " : "")}files in it are gone for good, on all drives.", false, [new("Recycle Bin", () => Bin(null).Bytes, () => { SHEmptyRecycleBin(0, null, 7); return null; })], Count: () => Bin(null).Count, Unit: "file"),
            new("history", "Browser history", "The list of pages you visited. Passwords and bookmarks stay.", false, History()),
            new("cookies", "Browser cookies", "You have to sign in to websites again.", false, Cookies()),
            new("recent", "Recent files and VLC history", "The recent lists in File Explorer, the Run box and VLC.", false, Recent(), Count: RecentCount),
        ];
    }

    public static List<CleanItem> Scan(StateFile state) => [.. Items(state).AsParallel().AsOrdered().Select(i =>
    {
        var (b, c) = (i.Spots.Sum(Size), i.Count == null ? 0 : Files.Safe(i.Count, 0));
        return new CleanItem(i.Id, i.Name, i.Lose, i.Safe, i.Safe && b > 0, b, c, i.Unit, i.Where);
    })];
    static long Size(Spot s) => Files.Safe(s.Size, 0);

    /// The part of this that is on drive C:. Only the Recycle Bin is on more drives.
    public static long OnC(IEnumerable<CleanItem> l) => l.Sum(i => i.Bytes) - Bin(null).Bytes + Bin(drive).Bytes;
    public static long InBin(string root) => Bin(root).Bytes;

    /// What the picture of the drive leaves out, because it counts as "can be cleaned".
    public static List<string> Folders(StateFile state) => [.. Items(state).Where(i => i.Id != "bin").SelectMany(i => i.Where ?? [])];

    public static (long Freed, List<Skipped> Skipped) Clean(StateFile state, IEnumerable<string> ids, Action<int, int, string>? tell = null)
    {
        // Two cleanings at once would count the same files twice.
        using var one = new Mutex(false, @"Global\Footprint-Clean");
        bool mine;
        try { mine = one.WaitOne(0); } catch (AbandonedMutexException) { mine = true; }
        if (!mine) throw new InvalidOperationException("Footprint is cleaning already. Try again in a moment.");
        try
        {
            var want = ids.ToHashSet();
            var l = Items(state).Where(i => want.Contains(i.Id)).ToList();
            var (freed, skipped) = (0L, new List<Skipped>());
            foreach (var (n, i) in l.Index())
            {
                tell?.Invoke(n, l.Count, i.Name);
                foreach (var s in i.Spots)
                {
                    var before = Size(s);
                    if (before == 0 && i.Count == null) continue;
                    var free = i.Id is "restore" or "parts" ? Free() : -1; // only Windows knows how big these are
                    try { if (s.Clean() is { } why) { skipped.Add(new(s.Name, why)); } }
                    catch (Exception e) when (e is IOException or UnauthorizedAccessException or SqliteException or System.ComponentModel.Win32Exception or ManagementException) { skipped.Add(new(s.Name, e.Message)); }
                    freed += Math.Max(0, free < 0 ? before - Size(s) : Free() - free);
                }
            }
            tell?.Invoke(l.Count, l.Count, "");
            state.Change(s => s.Freed(freed, DateTime.UtcNow));
            return (freed, [.. skipped.Distinct()]);
        }
        finally { one.ReleaseMutex(); }
    }
    static long Free() => new DriveInfo(drive).AvailableFreeSpace;

    // ---- reasons to leave something alone

    static string? Closed(string name, string exe)
    {
        var l = Process.GetProcessesByName(exe);
        var window = l.Any(p => p.MainWindowHandle != 0);
        foreach (var p in l) p.Dispose();
        return l.Length == 0 ? null : window ? $"{name} is open. Close it, then clean again." : $"{name} is still running in the background. Quit it, then clean again.";
    }

    /// Never in the middle of a Windows update.
    static string? Pending()
    {
        if (Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\WindowsUpdate\Auto Update\RebootRequired") is { } a) { a.Dispose(); return "Windows waits for a restart to finish an update. Restart the PC, then clean again."; }
        if (Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Component Based Servicing\RebootPending") is { } b) { b.Dispose(); return "Windows waits for a restart to finish an update. Restart the PC, then clean again."; }
        return Tool.Running("SetupHost", "SetupPrep") || Updates.Installing() ? "Windows is installing an update right now. Try again later." : null;
    }

    // ---- temporary files

    /// Each file or folder right inside Temp goes whole or stays whole: a setup that is still busy keeps everything it needs.
    static List<string> OldTemp(string root)
    {
        if (!Directory.Exists(root)) return [];
        var day = DateTime.UtcNow.AddDays(-1);
        var used = InUse();
        bool New(FileSystemInfo f) => f.LastWriteTimeUtc > day || f.CreationTimeUtc > day; // unpacked files often carry an old date
        return [.. new DirectoryInfo(root).EnumerateFileSystemInfos("*", Files.Flat).Where(e => Files.Safe(() => !New(e) && !used.Any(u => WinPath.Same(u, e.FullName) || WinPath.IsUnder(u, e.FullName)) && (e is not DirectoryInfo || !Files.Under(e.FullName).Any(New)), false)).Select(e => e.FullName)];
    }
    static string? CleanTemp(string root)
    {
        foreach (var p in OldTemp(root)) if (Directory.Exists(p)) { Files.Wipe(p); Files.Delete([p], root); } else Files.Delete([p], root);
        return null;
    }
    /// Programs that run from Temp right now, and files that a setup wants moved from there at the next restart.
    static List<string> InUse()
    {
        var l = new List<string>();
        foreach (var o in Tool.Ask("SELECT ExecutablePath FROM Win32_Process")) if (o.Text("ExecutablePath") is { Length: > 0 } p) l.Add(p);
        using var k = Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Control\Session Manager");
        // Read as it is: pairs of "from" and "to", where an empty "to" means delete.
        if (k?.GetValue("PendingFileRenameOperations") is string[] m) for (var i = 0; i + 1 < m.Length; i += 2) if (m[i + 1] != "") l.Add(m[i].Replace(@"\??\", ""));
        return l;
    }

    // ---- caches

    static string? Wipe(params IEnumerable<string> dirs) { foreach (var d in dirs) Files.Wipe(d); return null; }
    static string[] Profiles(string root) => Directory.Exists(root) ? Directory.GetDirectories(root, "*", Files.Flat) : [];

    static (List<Spot>, string[]) Caches()
    {
        var (l, where) = (new List<Spot>(), new List<string>());
        void Add(string name, string? exe, IEnumerable<string> dirs, string app = "")
        {
            string[] d = [.. dirs.Where(Directory.Exists)];
            if (d.Length == 0) return;
            l.Add(new(name, () => d.Sum(Files.Size), () => (exe == null ? null : Closed(app, exe)) ?? Wipe(d)));
            where.AddRange(d);
        }
        foreach (var (name, exe, folder) in chromes)
        {
            var root = Path.Combine(local, folder);
            Add(name + " cache", exe, [.. Profiles(root).SelectMany(p => new[] { @"Cache\Cache_Data", "Code Cache", "GPUCache", "DawnGraphiteCache", "DawnWebGPUCache" }.Select(c => Path.Combine(p, c))), Path.Combine(root, "ShaderCache"), Path.Combine(root, "GrShaderCache"), Path.Combine(root, "GraphiteDawnCache")], name);
        }
        Add("Firefox cache", "firefox", Profiles(Path.Combine(local, firefox)).Select(p => Path.Combine(p, "cache2")), "Firefox");
        Add("Discord cache", "Discord", new[] { "Cache", "Code Cache", "GPUCache" }.Select(c => Path.Combine(roaming, "discord", c)), "Discord");
        Add("Graphics cache", null, [Path.Combine(local, "D3DSCache"), Path.Combine(local, @"NVIDIA\DXCache"), Path.Combine(local, @"NVIDIA\GLCache"), Path.Combine(local, @"AMD\DxCache"), Path.Combine(local, @"AMD\DxcCache")]);
        return (l, [.. where]);
    }

    // ---- Windows Update, upgrades, restore points, old parts

    static string? CleanUpdates(string dir)
    {
        // Windows Update holds its files open. It starts again by itself whenever Windows needs it.
        var on = Tool.Ask("SELECT State FROM Win32_Service WHERE Name='wuauserv'").FirstOrDefault()?.Text("State") == "Running";
        if (on) Tool.Run(Tool.System32("net.exe"), "stop wuauserv /y", TimeSpan.FromMinutes(1));
        try { return Wipe(dir); } finally { if (on) Tool.Run(Tool.System32("net.exe"), "start wuauserv", TimeSpan.FromMinutes(1)); }
    }

    /// Windows' own Disk Cleanup does it. It leaves some folders behind now and then, and those go afterwards.
    static string? OldWindows(string part, params string[] dirs)
    {
        if (dirs.Any(d => WinPath.Same(d, windows) || WinPath.IsUnder(windows, d))) throw new UnreachableException();
        using (var k = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Explorer\VolumeCaches\" + part, true))
            if (k != null)
            {
                k.SetValue("StateFlags0077", 2, RegistryValueKind.DWord);
                try { DiskCleanup(dirs); }
                catch (System.ComponentModel.Win32Exception) { } // some editions of Windows don't have it
                finally { k.DeleteValue("StateFlags0077", false); }
            }
        if (dirs.Any(Directory.Exists)) Files.AsOwner(() => { foreach (var d in dirs) Files.Wipe(d, true); });
        return dirs.Any(Directory.Exists) ? "Windows still holds some of it. Restart the PC, then clean again." : null;
    }

    /// Disk Cleanup can stay open for ever without doing anything, so it is stopped once the folders are gone, or nothing got smaller for three minutes.
    static void DiskCleanup(string[] dirs)
    {
        using var p = Process.Start(new ProcessStartInfo(Tool.System32("cleanmgr.exe"), "/sagerun:77") { UseShellExecute = false })!;
        var (size, since) = (long.MaxValue, Stopwatch.StartNew());
        while (!p.WaitForExit(15_000) && dirs.Any(Directory.Exists) && since.Elapsed < TimeSpan.FromMinutes(3))
            if (dirs.Sum(Files.Size) is var now && now < size) { size = now; since.Restart(); }
        if (!p.HasExited) p.Kill(true);
    }

    static List<int> RestorePoints() => [.. Tool.Ask("SELECT SequenceNumber FROM SystemRestore", @"root\default").Select(o => (int)o.Number("SequenceNumber")).Order()];
    static string? CleanRestorePoints() => RestorePoints().SkipLast(1).Count(n => SRRemoveRestorePoint(n) != 0) is > 0 and var bad ? $"Windows kept {bad} of them." : null;
    [DllImport("srclient.dll")] static extern int SRRemoveRestorePoint(int number);

    /// Asks Windows how much of its own folder is old versions. Takes a minute or more. Store: the size of Windows' store of parts, without what it shares with the rest of Windows.
    public static (long Old, long Store)? AskParts()
    {
        var (code, t) = Tool.Run(Tool.System32("Dism.exe"), "/English /Online /Cleanup-Image /AnalyzeComponentStore", TimeSpan.FromMinutes(20));
        if (code != 0) return null;
        long Of(string name) => Regex.Match(t, Regex.Escape(name) + @"\s*:\s*([\d.,]+)\s*(bytes|KB|MB|GB|TB)") is { Success: true } m ? (long)(double.Parse(m.Groups[1].Value.Replace(",", ""), System.Globalization.CultureInfo.InvariantCulture) * Math.Pow(1024, Array.IndexOf(["bytes", "KB", "MB", "GB", "TB"], m.Groups[2].Value))) : 0;
        var old = t.Contains("Cleanup Recommended : Yes") ? Of("Backups and Disabled Features") + Of("Cache and Temporary Data") : 0;
        return (old, Math.Max(0, Of("Actual Size of Component Store") - Of("Shared with Windows")));
    }
    static string? CleanParts(StateFile state)
    {
        var (code, _) = Tool.Run(Tool.System32("Dism.exe"), "/English /Online /Cleanup-Image /StartComponentCleanup", TimeSpan.FromMinutes(60));
        if (code != 0) return code == null ? "Windows took more than an hour, so it was stopped." : "Windows could not do it right now. Restart the PC, then clean again.";
        state.Change(s => s.OldParts = 0);
        return null;
    }

    // ---- what the person did

    static List<Spot> History()
    {
        var l = new List<Spot>();
        foreach (var (name, exe, folder) in chromes)
        {
            string[] f = [.. Profiles(Path.Combine(local, folder)).SelectMany(p => new[] { "History", "History-journal", "Visited Links", "Top Sites", "Top Sites-journal" }.Select(n => Path.Combine(p, n))).Where(File.Exists)];
            if (f.Length > 0) l.Add(new(name + " history", () => f.Sum(Files.Size), () => Closed(name, exe) ?? Gone(f, Path.Combine(local, folder))));
        }
        string[] db = [.. Profiles(Path.Combine(roaming, firefox)).Select(p => Path.Combine(p, "places.sqlite")).Where(File.Exists)];
        if (db.Length > 0) l.Add(new("Firefox history", () => db.Sum(FirefoxPages) * 512, () => Closed("Firefox", "firefox") ?? CleanFirefox(db)));
        return l;
    }
    static List<Spot> Cookies()
    {
        var l = new List<Spot>();
        void Add(string name, string exe, string root, string[] files) { files = [.. files.Where(File.Exists)]; if (files.Length > 0) l.Add(new(name + " cookies", () => files.Sum(Files.Size), () => Closed(name, exe) ?? Gone(files, root))); }
        foreach (var (name, exe, folder) in chromes) Add(name, exe, Path.Combine(local, folder), [.. Profiles(Path.Combine(local, folder)).SelectMany(p => new[] { Path.Combine(p, @"Network\Cookies"), Path.Combine(p, @"Network\Cookies-journal") })]);
        Add("Firefox", "firefox", Path.Combine(roaming, firefox), [.. Profiles(Path.Combine(roaming, firefox)).SelectMany(p => new[] { "cookies.sqlite", "cookies.sqlite-wal", "cookies.sqlite-shm" }.Select(n => Path.Combine(p, n)))]);
        return l;
    }
    static string? Gone(string[] files, string root) { Files.Delete(files, root); return null; }

    static SqliteCommand Sql(string file, string text, SqliteOpenMode mode)
    {
        var db = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = file, Mode = mode, Pooling = false }.ToString());
        db.Open();
        var c = db.CreateCommand();
        c.CommandText = text;
        return c;
    }
    /// Pages that are only history. Bookmarked ones are in the same file.
    static long FirefoxPages(string file)
    {
        try { using var c = Sql(file, "SELECT COUNT(*) FROM moz_places WHERE foreign_count=0", SqliteOpenMode.ReadOnly); using var db = c.Connection; return (long)c.ExecuteScalar()!; }
        catch (SqliteException) { return 0; }
    }
    static string? CleanFirefox(string[] files)
    {
        foreach (var f in files)
        {
            using var c = Sql(f, "DELETE FROM moz_historyvisits; DELETE FROM moz_inputhistory; DELETE FROM moz_places WHERE foreign_count=0; VACUUM;", SqliteOpenMode.ReadWrite); // foreign_count > 0 means bookmarked
            using var db = c.Connection;
            c.ExecuteNonQuery();
        }
        return null;
    }

    static readonly string links = Path.Combine(roaming, @"Microsoft\Windows\Recent"), vlc = Path.Combine(roaming, @"vlc\vlc-qt-interface.ini");
    static readonly string[] typed = ["RunMRU", "TypedPaths"];
    const string explorer = @"Software\Microsoft\Windows\CurrentVersion\Explorer\";
    static string[] Links() => Directory.Exists(links) ? Directory.GetFiles(links, "*.lnk", Files.Flat) : [];
    static long Typed() => typed.Sum(k => { using var r = Registry.CurrentUser.OpenSubKey(explorer + k); return r?.GetValueNames().Count(n => n != "MRUList") ?? 0; });
    static long RecentCount() => Links().Length + Typed() + (File.Exists(vlc) ? VlcTitles(File.ReadAllLines(vlc)) : 0);
    static List<Spot> Recent() =>
    [
        new("Recent files", () => 0, () =>
        {
            SHAddToRecentDocs(1, 0); // Windows' own way to empty its recent lists. What the person pinned stays.
            Files.Delete(Links(), links);
            foreach (var k in typed) Registry.CurrentUser.DeleteSubKeyTree(explorer + k, false);
            return null;
        }),
        new("VLC history", () => 0, () => !File.Exists(vlc) || VlcTitles(File.ReadAllLines(vlc)) == 0 ? null : Closed("VLC", "vlc") ?? CleanVlc())
    ];

    /// Lines in VLC's settings that hold the recent list.
    static IEnumerable<(string Line, bool Drop)> VlcRecents(IEnumerable<string> lines)
    {
        var inside = false;
        foreach (var l in lines)
        {
            if (l.StartsWith('[')) inside = l.Trim().Equals("[RecentsMRL]", StringComparison.OrdinalIgnoreCase);
            yield return (l, inside && (l.StartsWith("list=") || l.StartsWith("times=")) && !l.EndsWith("@Invalid()"));
        }
    }
    static long VlcTitles(IEnumerable<string> lines) => VlcRecents(lines).Where(l => l.Drop && l.Line.StartsWith("list=")).Sum(l => l.Line.Split(',').Length);
    static string? CleanVlc() { File.WriteAllLines(vlc, VlcRecents(File.ReadAllLines(vlc)).Where(l => !l.Drop).Select(l => l.Line).ToList()); return null; }

    [StructLayout(LayoutKind.Sequential)] struct BinInfo { public int Size; public long Bytes, Count; }
    [DllImport("shell32.dll", CharSet = CharSet.Unicode, EntryPoint = "SHQueryRecycleBinW")] static extern int SHQueryRecycleBin(string? root, ref BinInfo info);
    [DllImport("shell32.dll", CharSet = CharSet.Unicode, EntryPoint = "SHEmptyRecycleBinW")] static extern int SHEmptyRecycleBin(nint owner, string? root, int flags); // 7: no questions, no progress, no sound
    [DllImport("shell32.dll")] static extern void SHAddToRecentDocs(int kind, nint none);
    static (long Bytes, long Count) Bin(string? root) { var i = new BinInfo { Size = Marshal.SizeOf<BinInfo>() }; return SHQueryRecycleBin(root, ref i) == 0 ? (i.Bytes, i.Count) : default; }
}
