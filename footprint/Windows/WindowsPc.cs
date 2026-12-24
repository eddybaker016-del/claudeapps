using System.Collections.Concurrent;
using System.Diagnostics;
using System.Management;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text.RegularExpressions;
using Footprint.Core;
using Microsoft.Win32;

namespace Footprint.Windows;

/// Reads the real PC for the engine.
public sealed partial class WindowsPc(Store store, Func<string?> installers) : IPc
{
    const string Cv = @"Microsoft\Windows\CurrentVersion\";
    static readonly string tasks = Path.Combine(Environment.SystemDirectory, "Tasks");
    static readonly WindowsItems items = new();
    readonly Lock keeping = new();
    HashSet<ulong> baseline = [], latest = [];
    bool looked;

    static T Safe<T>(Func<T> f, T none) { try { return f(); } catch (Exception e) when (e is IOException or UnauthorizedAccessException or ManagementException or ArgumentException or System.ComponentModel.Win32Exception or System.Runtime.InteropServices.COMException) { return none; } }

    // ---- files

    public bool FileExists(string path) => File.Exists(path);
    public bool FolderExists(string path) => Directory.Exists(path);
    public bool DriveReady(string path) => Directory.Exists(path[..2] + "\\");
    public IEnumerable<string> FilesUnder(string folder) => Safe(() => Directory.EnumerateFiles(folder, "*", new System.IO.EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true, AttributesToSkip = FileAttributes.ReparsePoint }).Take(300_000).ToList(), []);
    public DateTime? CreatedUtc(string path) => Safe<DateTime?>(() => File.GetCreationTimeUtc(path), null);
    public string? ReadText(string path) => Safe(() => new FileInfo(path) is { Exists: true, Length: < 1_000_000 } ? File.ReadAllText(path) : null, null);
    public IEnumerable<string> SteamManifests(string folder) => Manifests(folder);
    public static IEnumerable<string> Manifests(string steamapps) => Safe(() => Directory.GetFiles(steamapps, "appmanifest_*.acf"), []).Select(f => Safe<string?>(() => File.ReadAllText(f), null)).OfType<string>().ToList();
    public string? ProductName(string exe) => Safe(() => FileVersionInfo.GetVersionInfo(exe).ProductName?.Trim() is { Length: > 0 } n ? n : null, null);
    public bool Exists(Item x) => items.Exists(x);

    /// Where the signed-in person's downloads go, also when the folder was moved.
    public static string Downloads => Reg.Open(Registry.CurrentUser, @"Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders") is { } k
        ? Use(k, r => Environment.ExpandEnvironmentVariables(Reg.Text(r, "{374DE290-123F-4565-9164-39C4925E467B}"))) is { Length: > 3 } d ? d : Home : Home;
    static string Home => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
    static T Use<T>(RegistryKey k, Func<RegistryKey, T> f) { using (k) return f(k); }
    readonly string downloads = Downloads;
    public bool InDownloads(string path) => WinPath.Parent(path) is { } d && WinPath.Same(d, downloads) && WinPath.Name(path) != "desktop.ini";

    public static DownloadList DownloadList(Store store) => new(store, Facts, p => Directory.Exists(p[..2] + "\\"));
    static FileFacts? Facts(string path) => Safe<FileFacts?>(() => new FileInfo(path) is { Exists: true } f ? new(f.CreationTimeUtc, f.LastWriteTimeUtc, f.Length, Site(path)) : null, null);
    /// Browsers note the website next to each download, in a hidden part of the file.
    static string Site(string path) => Safe(() => File.ReadAllLines(path + ":Zone.Identifier").Where(l => l.StartsWith("HostUrl=") || l.StartsWith("ReferrerUrl=")).OrderByDescending(l => l.StartsWith("ReferrerUrl=")).Select(l => l[(l.IndexOf('=') + 1)..]).FirstOrDefault() ?? "", "");

    // ---- what is new in the registry, services, startup and tasks

    static ulong Hash(string s)
    {
        var h = 14695981039346656037UL;
        foreach (var c in s) h = (h ^ char.ToUpperInvariant(c)) * 1099511628211UL;
        return h;
    }

    public void Rebase()
    {
        if (!looked) Look(false);
        (baseline, looked) = (latest, false);
    }
    public IReadOnlyList<Thing> NewSince() => Look(true);

    List<Thing> Look(bool compare)
    {
        var found = new List<Thing>();
        latest = [];
        looked = true;
        bool New(string path) { var h = Hash(path); latest.Add(h); return compare && !baseline.Contains(h); }

        void Keys(RegistryKey k, string path, bool below, int depth)
        {
            foreach (var n in Reg.Keys(k))
            {
                var p = path + "\\" + n;
                var top = New(p) && !below && Rules.SafeRegistry(p); // only the top new key is listed: it stands for everything below it
                if (depth >= 12 || Skip(p)) continue;
                using var c = Reg.Open(k, n);
                if (c == null) continue;
                // The time of a key is its last change, so an early one proves it was not made by a later install.
                if (top) found.Add(new(ItemKind.Registry, p, Reg.Says(c), Reg.Changed(c)));
                Keys(c, p, top || below, depth + 1);
            }
        }
        void Hive(RegistryKey root, string name)
        {
            using (var s = Reg.Open(root, "Software")) if (s != null) Keys(s, name + @"\Software", false, 0);
            foreach (var v in new[] { @"Software\", @"Software\WOW6432Node\" })
            {
                foreach (var b in new[] { "Uninstall", "App Paths" }) using (var k = Reg.Open(root, v + Cv + b)) if (k != null) Keys(k, $@"{name}\{v}{Cv}{b}", false, 0);
                var run = v + Cv + "Run";
                using var r = Reg.Open(root, run);
                if (r != null) foreach (var n in Reg.Values(r).Where(n => n != "")) if (New($@"{name}\{run}\{n}")) found.Add(new(ItemKind.Startup, $@"{name}\{run}\{n}", Reg.Text(r, n)));
            }
        }

        Hive(Registry.LocalMachine, "HKLM");
        foreach (var sid in Reg.Users()) using (var u = Reg.Open(Registry.Users, sid)) if (u != null) Hive(u, @"HKU\" + sid);
        using (var s = Reg.Open(Registry.LocalMachine, @"SYSTEM\CurrentControlSet\Services"))
            foreach (var n in s == null ? [] : Reg.Keys(s))
                using (var k = Reg.Open(s!, n))
                    // 0x40: Windows' own per-user copies
                    if (k != null && Reg.Text(k, "ImagePath") is { Length: > 0 } image && ((k.GetValue("Type") as int? ?? 0) & 0x40) == 0 && New("service " + n)) found.Add(new(ItemKind.Service, n, image.Replace(@"\??\", ""), Reg.Changed(k)));
        foreach (var f in Safe(() => Directory.EnumerateFiles(tasks, "*", new System.IO.EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true }).ToList(), []))
            if (f[tasks.Length..] is var t && !t.StartsWith(@"\Microsoft\", StringComparison.OrdinalIgnoreCase) && New("task " + t)) found.Add(new(ItemKind.Task, t, Rules.TaskText(ReadText(f) ?? ""), CreatedUtc(f)));
        return found;
    }

    // Windows rewrites its own branches all the time. The few places programs do use are read separately.
    static readonly string[] skip = [@"\Software\Microsoft", @"\WOW6432Node\Microsoft", @"\Software\Policies", @"\Classes\WOW6432Node", @"\Local Settings", @"\Software\RegisteredApplications"];
    static bool Skip(string p) => skip.Any(s => p.EndsWith(s, StringComparison.OrdinalIgnoreCase));

    public IReadOnlyList<UninstallEntry> UninstallEntries()
    {
        var l = new List<UninstallEntry>();
        void From(RegistryKey root, string name)
        {
            foreach (var v in new[] { @"Software\", @"Software\WOW6432Node\" })
            {
                using var k = Reg.Open(root, v + Cv + "Uninstall");
                foreach (var n in k == null ? [] : Reg.Keys(k))
                {
                    using var e = Reg.Open(k!, n);
                    if (e == null || Reg.Text(e, "DisplayName") is not { Length: > 0 } d || e.GetValue("SystemComponent") is 1 || Reg.Text(e, "ParentKeyName") != "") continue;
                    l.Add(new($@"{name}\{v}{Cv}Uninstall\{n}", d, Reg.Text(e, "InstallLocation").Trim('"'), Reg.Text(e, "UninstallString"), Reg.Text(e, "DisplayIcon").Trim('"')));
                }
            }
        }
        From(Registry.LocalMachine, "HKLM");
        foreach (var sid in Reg.Users()) using (var u = Reg.Open(Registry.Users, sid)) if (u != null) From(u, @"HKU\" + sid);
        return l;
    }

    // ---- saved installers

    public static string HashFile(string f) { using var s = File.OpenRead(f); return Convert.ToHexString(SHA256.HashData(s)); }

    public string? KeepInstaller(string exe, int pid)
    {
        if (installers() is not { } folder) return null;
        return Safe(() =>
        {
            if (Rules.IsMsi(exe)) { if (MsiFile(pid) is not { } msi) return null; exe = msi; }
            var src = new FileInfo(exe);
            if (!src.Exists) return null;
            if (WinPath.IsUnder(exe, folder)) return exe;
            // A setup with its data in files next to it is useless alone.
            if (!InDownloads(exe) && src.Directory!.EnumerateFiles().Any(f => f.Extension.ToLowerInvariant() is ".cab" or ".bin" or ".msi" && f.Name != src.Name)) return null;
            lock (keeping)
            {
                Directory.CreateDirectory(folder);
                if (new DriveInfo(Path.GetPathRoot(Path.GetFullPath(folder))!).AvailableFreeSpace < src.Length + (2L << 30)) return null;
                var hash = HashFile(exe);
                if (store.InstallerWith(hash) is { } have && File.Exists(Path.Combine(folder, have))) return Path.Combine(folder, have);
                var to = Path.Combine(folder, src.Name);
                for (var i = 2; File.Exists(to); i++) to = Path.Combine(folder, $"{Path.GetFileNameWithoutExtension(src.Name)} ({i}){src.Extension}");
                src.CopyTo(to);
                store.KeptInstaller(hash, Path.GetFileName(to));
                return to;
            }
        }, null);
    }

    [GeneratedRegex("\"([^\"]+\\.msi)\"|(\\S+\\.msi)", RegexOptions.IgnoreCase)]
    private static partial Regex MsiInCommand();
    readonly ConcurrentDictionary<int, string> commands = [];

    /// Called the moment msiexec starts. A small install can be over before anyone asks again, and then nobody knows which file it was.
    public void RememberCommand(int pid) { if (CommandLine(pid) is { } c) commands[pid] = c; else commands.TryRemove(pid, out _); }

    string? MsiFile(int pid)
    {
        if (!commands.TryRemove(pid, out var c)) c = CommandLine(pid);
        return c != null && MsiInCommand().Match(c) is { Success: true } m && m.Value.Trim('"') is var f && Path.IsPathFullyQualified(f) ? f : null;
    }

    [StructLayout(LayoutKind.Sequential)] struct NativeText { public ushort Bytes, Room; public nint At; }
    [DllImport("kernel32.dll")] static extern nint OpenProcess(uint access, bool inherit, int pid);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(nint h);
    [DllImport("ntdll.dll")] static extern int NtQueryInformationProcess(nint process, int what, nint buffer, int size, out int needed);

    /// Straight from Windows in well under a millisecond. The usual way (WMI) can take seconds.
    static string? CommandLine(int pid)
    {
        var h = OpenProcess(0x1000, false, pid); // may only ask about it
        if (h == 0) return null;
        var size = 70_000; // a command line is at most 65,534 bytes
        var b = Marshal.AllocHGlobal(size);
        try { return NtQueryInformationProcess(h, 60, b, size, out _) == 0 && Marshal.PtrToStructure<NativeText>(b) is { At: not 0 } t ? Marshal.PtrToStringUni(t.At, t.Bytes / 2) : null; }
        finally { Marshal.FreeHGlobal(b); CloseHandle(h); }
    }
}
