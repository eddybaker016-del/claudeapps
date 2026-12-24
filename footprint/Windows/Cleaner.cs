using System.Diagnostics;
using System.Runtime.InteropServices;
using Footprint.Core;
using Microsoft.Data.Sqlite;
using Microsoft.Win32;

namespace Footprint.Windows;

public sealed record CleanSpot(string Id, string Name, string Note, bool On, bool Ask, long Bytes, long Count);

/// Temp files, the Recycle Bin and history. Cleaning is final, so only things that rebuild themselves are ticked by default.
public static class Cleaner
{
    sealed record Spot(string Id, string Name, string Note, bool On, Func<long> Size, Func<string?> Clean, bool Ask = false, Func<long>? Count = null);

    static readonly string local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), roaming = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
    static readonly System.IO.EnumerationOptions deep = new() { RecurseSubdirectories = true, IgnoreInaccessible = true, AttributesToSkip = FileAttributes.ReparsePoint };
    static readonly System.IO.EnumerationOptions flat = new() { IgnoreInaccessible = true, AttributesToSkip = FileAttributes.ReparsePoint };

    static IEnumerable<Spot> Spots()
    {
        var day = TimeSpan.FromDays(1);
        // Someone may have pointed TEMP at a folder with real work in it.
        string[] temp = [.. new[] { Path.GetTempPath() }.Where(t => WinPath.Has(t, @"\Temp\")), Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "Temp")];
        yield return new("temp", "Temporary files", "Windows and program temp folders, older than a day", true, () => temp.Sum(t => Size(Files(t, day))), () => Wipe(temp, day));
        yield return new("bin", "Recycle Bin", "Files you deleted, in case you want one back", false, BinSize, () => { SHEmptyRecycleBin(0, null, 7); return null; }, Ask: true);
        if (Directory.Exists(Path.Combine(roaming, "discord")))
        {
            string[] d = [Path.Combine(roaming, @"discord\Cache"), Path.Combine(roaming, @"discord\Code Cache"), Path.Combine(roaming, @"discord\GPUCache")];
            yield return new("discord", "Discord cache", "Pictures and videos already seen", true, () => d.Sum(x => Size(Files(x))), () => Closed("Discord") ?? Wipe(d));
        }
        var vlc = Path.Combine(roaming, @"vlc\vlc-qt-interface.ini");
        if (File.Exists(vlc)) yield return new("vlc", "VLC history", "Recently played list and where you stopped", false, () => 0, () => Closed("vlc") ?? CleanVlc(vlc), Count: () => VlcTitles(File.ReadAllLines(vlc)));
        foreach (var (id, name, exe, dir) in new[] { ("chrome", "Chrome", "chrome", @"Google\Chrome\User Data"), ("edge", "Edge", "msedge", @"Microsoft\Edge\User Data"), ("brave", "Brave", "brave", @"BraveSoftware\Brave-Browser\User Data") })
        {
            var root = Path.Combine(local, dir);
            if (!Directory.Exists(root)) continue;
            string[] In(params string[] names) => [.. Directory.EnumerateDirectories(root, "*", flat).SelectMany(p => names.Select(n => Path.Combine(p, n)))];
            yield return new(id + "-cache", name + " cache", "Copies of pages and pictures. They download again when needed", true, () => In(@"Cache\Cache_Data", "Code Cache").Sum(x => Size(Files(x))), () => Closed(exe, name) ?? Wipe(In(@"Cache\Cache_Data", "Code Cache")));
            yield return new(id + "-history", name + " history", "Pages visited. Saved passwords and bookmarks stay", false, () => Size(In("History", "History-journal")), () => Closed(exe, name) ?? Delete(In("History", "History-journal", "Visited Links", "Top Sites")));
            yield return new(id + "-cookies", name + " cookies", "You will be signed out of websites", false, () => Size(In(@"Network\Cookies")), () => Closed(exe, name) ?? Delete(In(@"Network\Cookies", @"Network\Cookies-journal")));
        }
        var fox = Path.Combine(roaming, @"Mozilla\Firefox\Profiles");
        if (Directory.Exists(fox))
        {
            string[] Db() => [.. Directory.EnumerateDirectories(fox, "*", flat).Select(p => Path.Combine(p, "places.sqlite")).Where(File.Exists)];
            yield return new("firefox-history", "Firefox history", "Pages visited. Saved passwords and bookmarks stay", false, () => Size(Db()), () => Closed("firefox", "Firefox") ?? CleanFirefox(Db()));
        }
        string[] recent = [Path.Combine(roaming, @"Microsoft\Windows\Recent")];
        yield return new("recent", "Windows recent files", "Recent list in File Explorer and jump lists. Pinned items go too", false, () => Size(Files(recent[0])), () => Wipe(recent));
        yield return new("run", "Run box and address bar", "What you typed in Run and in File Explorer", false, () => 0, () =>
        {
            foreach (var k in new[] { "RunMRU", "TypedPaths" }) Registry.CurrentUser.DeleteSubKeyTree(@"Software\Microsoft\Windows\CurrentVersion\Explorer\" + k, false);
            return null;
        });
    }

    public static List<CleanSpot> Scan() => [.. Spots().Select(s => new CleanSpot(s.Id, s.Name, s.Note, s.On, s.Ask, Try(s.Size), s.Count == null ? 0 : Try(s.Count)))];

    /// Cleans the chosen spots. Returns the bytes freed and a line for each one that could not be cleaned.
    public static (long Freed, List<string> Problems) Clean(IEnumerable<string> ids)
    {
        var want = ids.ToHashSet();
        var (freed, bad) = (0L, new List<string>());
        foreach (var s in Spots().Where(s => want.Contains(s.Id)).ToList())
        {
            var before = Try(s.Size);
            try { if (s.Clean() is { } why) { bad.Add(why); continue; } }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or SqliteException) { bad.Add($"{s.Name}: {e.Message}"); }
            freed += Math.Max(0, before - Try(s.Size));
        }
        return (freed, bad);
    }

    static long Try(Func<long> f) { try { return f(); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return 0; } }
    static string? Closed(string process, string? name = null)
    {
        var l = Process.GetProcessesByName(process);
        foreach (var p in l) p.Dispose();
        return l.Length == 0 ? null : $"Close {name ?? process} first, then clean again";
    }

    static IEnumerable<string> Files(string dir, TimeSpan? older = null) =>
        !Directory.Exists(dir) ? [] : Directory.EnumerateFiles(dir, "*", deep).Where(f => older == null || DateTime.UtcNow - Written(f) > older);
    // A setup may unpack files that carry an old date, so the day it arrived counts too.
    static DateTime Written(string f) { try { return new[] { File.GetLastWriteTimeUtc(f), File.GetCreationTimeUtc(f) }.Max(); } catch (IOException) { return DateTime.UtcNow; } catch (UnauthorizedAccessException) { return DateTime.UtcNow; } }
    static long Size(IEnumerable<string> files) => files.Sum(f => { try { var i = new FileInfo(f); return i.Exists ? i.Length : 0; } catch (IOException) { return 0; } catch (UnauthorizedAccessException) { return 0; } });

    static string? Delete(IEnumerable<string> files)
    {
        foreach (var f in files) try { File.Delete(f); } catch (IOException) { } catch (UnauthorizedAccessException) { } // in use: skipped
        return null;
    }
    static string? Wipe(IEnumerable<string> dirs, TimeSpan? older = null)
    {
        foreach (var d in dirs.Where(Directory.Exists))
        {
            Delete(Files(d, older).ToList());
            foreach (var s in Directory.EnumerateDirectories(d, "*", deep).OrderByDescending(x => x.Length).ToList())
                try { if ((older == null || DateTime.UtcNow - Directory.GetLastWriteTimeUtc(s) > older) && !Directory.EnumerateFileSystemEntries(s).Any()) Directory.Delete(s); } catch (IOException) { } catch (UnauthorizedAccessException) { }
        }
        return null;
    }

    /// Lines in VLC's settings that hold the recent list.
    public static IEnumerable<(string Line, bool Drop)> VlcRecents(IEnumerable<string> lines)
    {
        var inside = false;
        foreach (var l in lines)
        {
            if (l.StartsWith('[')) inside = l.Trim().Equals("[RecentsMRL]", StringComparison.OrdinalIgnoreCase);
            yield return (l, inside && (l.StartsWith("list=") || l.StartsWith("times=")) && !l.EndsWith("@Invalid()"));
        }
    }
    static long VlcTitles(IEnumerable<string> lines) => VlcRecents(lines).Where(l => l.Drop && l.Line.StartsWith("list=")).Sum(l => l.Line.Split(',').Length);
    static string? CleanVlc(string f)
    {
        File.WriteAllLines(f, VlcRecents(File.ReadAllLines(f)).Where(l => !l.Drop).Select(l => l.Line).ToList());
        return null;
    }
    static string? CleanFirefox(string[] files)
    {
        foreach (var f in files)
        {
            using var db = new SqliteConnection(new SqliteConnectionStringBuilder { DataSource = f, Pooling = false }.ToString());
            db.Open();
            using var c = db.CreateCommand();
            c.CommandText = "DELETE FROM moz_historyvisits; DELETE FROM moz_inputhistory; DELETE FROM moz_places WHERE foreign_count=0; VACUUM;"; // foreign_count > 0 means bookmarked
            c.ExecuteNonQuery();
        }
        return null;
    }

    [StructLayout(LayoutKind.Sequential)] struct BinInfo { public int Size; public long Bytes, Count; }
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)] static extern int SHQueryRecycleBin(string? root, ref BinInfo info);
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)] static extern int SHEmptyRecycleBin(nint owner, string? root, int flags); // 7: no questions, no progress, no sound
    static long BinSize() { var i = new BinInfo { Size = Marshal.SizeOf<BinInfo>() }; return SHQueryRecycleBin(null, ref i) == 0 ? i.Bytes : 0; }
}
