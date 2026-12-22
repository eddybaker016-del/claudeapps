using System.Diagnostics;
using System.Management;
using Footprint.Core;
using Microsoft.Win32;

namespace Footprint.Tracker;

/// Reads the real PC for the engine.
sealed class WindowsProbe(string installers) : ISystemProbe
{
    const string Uninstall = @"Microsoft\Windows\CurrentVersion\Uninstall";
    static readonly string tasks = Path.Combine(Environment.SystemDirectory, "Tasks");
    HashSet<ulong> baseline = [];
    HashSet<ulong>? fresh;

    public bool FileExists(string path) => File.Exists(path);
    public DateTime? CreatedUtc(string path) { try { return File.GetCreationTimeUtc(path); } catch (IOException) { return null; } catch (UnauthorizedAccessException) { return null; } }
    public string? ReadText(string path) { try { return new FileInfo(path) is { Exists: true, Length: < 1_000_000 } ? File.ReadAllText(path) : null; } catch (IOException) { return null; } catch (UnauthorizedAccessException) { return null; } }

    public static IEnumerable<string> SteamManifests(string steamapps)
    {
        string[] l;
        try { l = Directory.GetFiles(steamapps, "appmanifest_*.acf"); } catch (IOException) { yield break; }
        foreach (var f in l) { string? t = null; try { t = File.ReadAllText(f); } catch (IOException) { } if (t != null) yield return t; }
    }

    static ulong Hash(string s)
    {
        var h = 14695981039346656037UL;
        foreach (var c in s) h = (h ^ char.ToUpperInvariant(c)) * 1099511628211UL;
        return h;
    }

    public void Rebase()
    {
        if (fresh == null) Walk([], null);
        baseline = fresh!;
        fresh = null;
    }

    public IReadOnlyList<(ItemKind Kind, string Path)> NewSince()
    {
        var l = new List<(ItemKind, string)>();
        Walk(baseline, l);
        return l;
    }

    static IEnumerable<string> Users() => Registry.Users.GetSubKeyNames().Where(s => s.StartsWith("S-1-5-21-") && !s.EndsWith("_Classes"));

    void Walk(HashSet<ulong> known, List<(ItemKind, string)>? added)
    {
        fresh = [];
        void See(ItemKind k, string path) { var h = Hash(path); fresh.Add(h); if (added != null && !known.Contains(h)) added.Add((k, path)); }
        void Keys(RegistryKey k, string path, bool parentNew, int depth)
        {
            foreach (var n in Names(k))
            {
                var p = path + "\\" + n;
                var h = Hash(p);
                fresh.Add(h);
                var isNew = added != null && !known.Contains(h);
                // Only the top new key is listed: it stands for everything below it.
                if (isNew && !parentNew && Rules.SafeRegistry(p)) added!.Add((ItemKind.Registry, p));
                if (depth < 12 && !SkipBranch(p)) using (var c = Open(k, n)) if (c != null) Keys(c, p, isNew && Rules.SafeRegistry(p) || parentNew, depth + 1);
            }
        }
        void Hive(RegistryKey root, string name)
        {
            using (var s = Open(root, "Software")) if (s != null) Keys(s, name + @"\Software", false, 0);
            foreach (var v in new[] { @"Software\", @"Software\WOW6432Node\" })
            {
                foreach (var b in new[] { "Uninstall", "App Paths" }) using (var k = Open(root, v + @"Microsoft\Windows\CurrentVersion\" + b)) if (k != null) Keys(k, $@"{name}\{v}Microsoft\Windows\CurrentVersion\{b}", false, 0);
                var run = v + @"Microsoft\Windows\CurrentVersion\Run";
                using var r = Open(root, run);
                if (r != null) foreach (var n in r.GetValueNames().Where(n => n != "")) See(ItemKind.Startup, $@"{name}\{run}\{n}");
            }
        }
        Hive(Registry.LocalMachine, "HKLM");
        foreach (var sid in Users()) using (var u = Open(Registry.Users, sid)) if (u != null) Hive(u, @"HKU\" + sid);
        using (var s = Open(Registry.LocalMachine, @"SYSTEM\CurrentControlSet\Services"))
            foreach (var n in s == null ? [] : Names(s))
                using (var k = Open(s!, n))
                    if (k?.GetValue("ImagePath") is string && (Convert.ToInt32(k.GetValue("Type") ?? 0) & 0x40) == 0) See(ItemKind.Service, n); // 0x40: Windows' own per-user copies
        try
        {
            foreach (var f in Directory.EnumerateFiles(tasks, "*", new System.IO.EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true }))
                if (f[tasks.Length..] is var t && !t.StartsWith(@"\Microsoft\", StringComparison.OrdinalIgnoreCase)) See(ItemKind.Task, t);
        }
        catch (IOException) { }
    }

    // Windows rewrites its own branches all the time. The three places programs do use are read separately.
    static bool SkipBranch(string p) => p.EndsWith(@"\Software\Microsoft", StringComparison.OrdinalIgnoreCase) || p.EndsWith(@"\WOW6432Node\Microsoft", StringComparison.OrdinalIgnoreCase)
        || p.EndsWith(@"\Software\Policies", StringComparison.OrdinalIgnoreCase) || p.EndsWith(@"\Classes\WOW6432Node", StringComparison.OrdinalIgnoreCase) || p.EndsWith(@"\Local Settings", StringComparison.OrdinalIgnoreCase);
    static string[] Names(RegistryKey k) { try { return k.GetSubKeyNames(); } catch (IOException) { return []; } catch (UnauthorizedAccessException) { return []; } }
    static RegistryKey? Open(RegistryKey k, string n) { try { return k.OpenSubKey(n); } catch (System.Security.SecurityException) { return null; } catch (IOException) { return null; } catch (UnauthorizedAccessException) { return null; } }

    public IReadOnlyList<UninstallEntry> UninstallEntries()
    {
        var l = new List<UninstallEntry>();
        void From(RegistryKey root, string name)
        {
            foreach (var v in new[] { @"Software\", @"Software\WOW6432Node\" })
            {
                using var k = Open(root, v + Uninstall);
                foreach (var n in k == null ? [] : Names(k))
                {
                    using var e = Open(k!, n);
                    if (e?.GetValue("DisplayName") is not string d || e.GetValue("SystemComponent") is 1) continue;
                    l.Add(new($@"{name}\{v}{Uninstall}\{n}", d, (e.GetValue("InstallLocation") as string ?? "").Trim('"'), e.GetValue("UninstallString") as string ?? ""));
                }
            }
        }
        From(Registry.LocalMachine, "HKLM");
        foreach (var sid in Users()) using (var u = Open(Registry.Users, sid)) if (u != null) From(u, @"HKU\" + sid);
        return l;
    }

    public string? ProductName(string exe) { try { return FileVersionInfo.GetVersionInfo(exe).ProductName?.Trim() is { Length: > 0 } n ? n : null; } catch (FileNotFoundException) { return null; } }

    public string? KeepInstaller(string exe, int pid)
    {
        try
        {
            if (WinPath.Name(exe).Equals("msiexec.exe", StringComparison.OrdinalIgnoreCase))
            {
                if (MsiFile(pid) is not { } msi) return null;
                exe = msi;
            }
            var src = new FileInfo(exe);
            if (!src.Exists || WinPath.IsUnder(exe, installers)) return src.Exists ? exe : null;
            Directory.CreateDirectory(installers);
            if (new DriveInfo(Path.GetPathRoot(installers)!).AvailableFreeSpace < src.Length * 2) return null;
            var to = Path.Combine(installers, src.Name);
            for (var i = 2; File.Exists(to); i++)
            {
                if (new FileInfo(to) is var f && f.Length == src.Length && f.LastWriteTimeUtc == src.LastWriteTimeUtc) return to;
                to = Path.Combine(installers, $"{Path.GetFileNameWithoutExtension(src.Name)} ({i}){src.Extension}");
            }
            src.CopyTo(to);
            return to;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or ManagementException) { Console.Error.WriteLine($"Could not keep the installer: {e.Message}"); return null; }
    }

    static string? MsiFile(int pid)
    {
        using var q = new ManagementObjectSearcher($"SELECT CommandLine FROM Win32_Process WHERE ProcessId={pid}");
        foreach (var o in q.Get())
            if (o["CommandLine"] is string c && System.Text.RegularExpressions.Regex.Match(c, "\"([^\"]+\\.msi)\"|(\\S+\\.msi)", System.Text.RegularExpressions.RegexOptions.IgnoreCase) is { Success: true } m)
                return Path.IsPathFullyQualified(m.Value.Trim('"')) ? m.Value.Trim('"') : null;
        return null;
    }
}
