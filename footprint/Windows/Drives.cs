using System.Collections.Concurrent;
using Footprint.Core;

namespace Footprint.Windows;

/// What fills a drive. Used is only known before the parts are.
public sealed record DrivePicture(string Name, string Kind, long All, long? Used, long Windows, long Apps, long Yours, long Clean, long Free, bool Ok, string Health);

public static class Drives
{
    static readonly string c = Path.GetPathRoot(Environment.SystemDirectory)!, windows = Environment.GetFolderPath(Environment.SpecialFolder.Windows);
    static IEnumerable<DriveInfo> Fixed() => DriveInfo.GetDrives().Where(d => d is { DriveType: DriveType.Fixed, IsReady: true });

    public static bool Known(State s) => s.Measured != null && DateTime.UtcNow - s.Measured < TimeSpan.FromDays(1);

    /// Adds everything up. Takes minutes, so it runs in the background and only once a day.
    public static void Measure(StateFile state)
    {
        Files.LookEverywhere();
        var old = Cleaner.AskParts();
        var skip = Cleaner.Folders(state).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var apps = AppList.Folders();
        var sizes = new ConcurrentDictionary<string, long>(StringComparer.OrdinalIgnoreCase);
        var drives = new ConcurrentDictionary<string, long>(StringComparer.OrdinalIgnoreCase);

        // Each app folder on its own, without the apps inside it.
        var each = apps.ToHashSet(StringComparer.OrdinalIgnoreCase);
        long Walk(string dir, bool top)
        {
            if (!top && each.Contains(dir) || skip.Contains(dir)) return 0;
            var (sum, below) = (0L, new List<string>());
            try { foreach (var e in new DirectoryInfo(dir).EnumerateFileSystemInfos("*", Files.Flat)) if (e is FileInfo f) { if (!skip.Contains(f.FullName)) sum += Files.OnDisk(f); } else below.Add(e.FullName); }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
            foreach (var b in below) sum += Walk(b, false);
            return sum;
        }
        var user = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        string[] shared = [c + "Program Files", c + "Program Files (x86)", c + "ProgramData", Path.Combine(user, "AppData"), .. Fixed().Where(d => !WinPath.Same(d.Name, c)).SelectMany(d => new[] { d.Name + "Program Files", d.Name + "Program Files (x86)", d.Name + "WindowsApps", d.Name + "XboxGames" })];
        Parallel.ForEach(apps, new ParallelOptions { MaxDegreeOfParallelism = 2 }, a => { var n = sizes[a] = Walk(a, true); drives.AddOrUpdate(a[..3].ToUpperInvariant(), n, (_, x) => x + n); });
        foreach (var d in shared.Where(Directory.Exists).Where(d => !each.Contains(d))) { var n = Walk(d, false); drives.AddOrUpdate(d[..3].ToUpperInvariant(), n, (_, x) => x + n); }

        // Windows' store of parts mostly holds second names for files that are counted already, so Windows itself is asked about that one.
        skip.Add(Path.Combine(windows, "WinSxS"));
        var win = Walk(windows, true) + (old?.Store ?? 0) + new[] { "pagefile.sys", "hiberfil.sys", "swapfile.sys" }.Sum(f => Files.Size(c + f)) + Tool.Ask("SELECT UsedSpace FROM Win32_ShadowStorage").Sum(o => o.Number("UsedSpace"));
        state.Change(s => (s.Windows, s.Programs, s.Sizes, s.OldParts, s.Measured) = (win, new(drives), new(sizes), old?.Old ?? 0, DateTime.UtcNow));
    }

    /// clean: what can be cleaned on drive C:.
    public static List<DrivePicture> All(State s, long clean)
    {
        var kinds = Kinds();
        return [.. Fixed().Select(d =>
        {
            var main = WinPath.Same(d.Name, c);
            var (all, free) = (d.TotalSize, d.TotalFreeSpace);
            var can = Math.Min(all - free, main ? clean : Cleaner.InBin(d.Name));
            var rest = all - free - can;
            var win = Math.Min(rest, main ? s.Windows : 0);
            var app = Math.Min(rest - win, s.Programs.GetValueOrDefault(d.Name.ToUpperInvariant()));
            var (kind, ok, health) = kinds.GetValueOrDefault(d.Name[0], ("Drive", true, ""));
            var known = s.Measured != null;
            return new DrivePicture($"Drive {d.Name[..2]}", kind, all, known ? null : rest, known ? win : 0, known ? app : 0, known ? rest - win - app : 0, can, free, ok, health);
        })];
    }

    static Dictionary<char, (string, bool, string)> Kinds()
    {
        const string where = @"root\Microsoft\Windows\Storage";
        var disks = Tool.Ask("SELECT DeviceId, MediaType, HealthStatus FROM MSFT_PhysicalDisk", where).ToDictionary(o => o.Text("DeviceId"), o => (Media: o.Number("MediaType"), Health: o.Number("HealthStatus")));
        var l = new Dictionary<char, (string, bool, string)>();
        foreach (var p in Tool.Ask("SELECT DiskNumber, DriveLetter FROM MSFT_Partition", where))
            if (p["DriveLetter"] is { } v && Convert.ToChar(v) is > ' ' and var letter && disks.TryGetValue(p.Text("DiskNumber"), out var d))
                l[letter] = (d.Media switch { 3 => "Hard disk", 4 => "SSD", _ => "Drive" }, d.Health == 0 || d.Health > 2, d.Health switch { 0 => "Windows says this drive is healthy.", 1 => "Windows warns that this drive may fail. Copy your files to another drive soon.", 2 => "Windows says this drive is failing. Copy your files to another drive now.", _ => "" });
        return l;
    }
}
