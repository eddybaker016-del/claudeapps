using System.Diagnostics;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Text;
using Footprint.Core;
using Microsoft.Win32;
using global::Windows.Networking.Connectivity;

namespace Footprint.Windows;

public sealed record InstalledApp(string Id, string Name, string? Folder, long Bytes, DateTime? Used, DateTime? At, long Memory, int Cpu, long Net, string? Site);

/// The installed apps, from the same list Windows Settings shows, with what Windows knows about how they are used.
public static class AppList
{
    const string Cv = @"Software\Microsoft\Windows\CurrentVersion\Uninstall", Cv32 = @"Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall";
    sealed record Entry(string Id, string Name, string? Folder, long Estimate, DateTime? At, string Site, string Uninstall);

    static (RegistryKey Root, string Path) Place(string id) => id[..id.IndexOf('|')] switch { "pc" => (Registry.LocalMachine, Cv), "pc32" => (Registry.LocalMachine, Cv32), "me" => (Registry.CurrentUser, Cv), _ => throw new InvalidOperationException("Unknown app") };

    static List<Entry> Entries()
    {
        var l = new List<Entry>();
        foreach (var src in new[] { "pc|", "pc32|", "me|" })
        {
            var (root, path) = Place(src);
            using var all = Reg.Open(root, path);
            foreach (var n in all == null ? [] : Reg.Keys(all))
            {
                using var k = Reg.Open(all!, n);
                if (k == null) continue;
                string T(string v) => Reg.Text(k, v).Trim();
                // The same things Windows Settings hides: parts of other apps and updates.
                if (T("DisplayName") is not { Length: > 0 } name || T("UninstallString") is not { Length: > 0 } un || T("SystemComponent") == "1" || T("ParentKeyName") != "" || T("ReleaseType").Contains("Update")) continue;
                l.Add(new(src + n, name, Folder(T("InstallLocation"), T("DisplayIcon"), un), k.GetValue("EstimatedSize") is int kb ? (long)(uint)kb * 1024 : 0,
                    DateTime.TryParseExact(T("InstallDate"), "yyyyMMdd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var d) ? d : Reg.Changed(k), T("URLInfoAbout"), un));
            }
        }
        return [.. l.DistinctBy(e => (e.Name, e.Folder?.ToLowerInvariant()))];
    }

    static string? Folder(string own, string icon, string uninstall)
    {
        foreach (var f in new[] { own, WinPath.Parent(icon.Split(',')[0].Trim('"', ' ')), WinPath.Parent(AppRules.Command(uninstall).Exe) })
            if (f is { Length: > 3 } && WinPath.Norm(Environment.ExpandEnvironmentVariables(f.Trim('"', ' '))) is var p && AppRules.OwnFolder(p) && Directory.Exists(p) && !WinPath.Has(p, @"\Package Cache\") && !WinPath.Has(p, @"\InstallShield Installation Information\")) return p;
        return null;
    }

    public static List<string> Folders() => [.. Entries().Select(e => e.Folder).OfType<string>().Distinct(StringComparer.OrdinalIgnoreCase)];

    public static List<InstalledApp> All(IReadOnlyDictionary<string, long> sizes)
    {
        var l = Entries();
        var (used, now, net) = (Used(), Now(), Net());
        var folders = l.Select(e => e.Folder).OfType<string>().ToHashSet(StringComparer.OrdinalIgnoreCase);
        // Steam's folder holds its games too, so each program file belongs to the closest folder.
        string? Home(string exe) { for (var d = WinPath.Parent(exe); d != null; d = WinPath.Parent(d)) if (folders.Contains(d)) return d; return null; }
        ILookup<string, T> By<T>(IEnumerable<T> x, Func<T, string> exe) => x.Select(v => (v, Home(exe(v)))).Where(v => v.Item2 != null).ToLookup(v => v.Item2!, v => v.v, StringComparer.OrdinalIgnoreCase);
        var (u, n, i) = (By(used, x => x.Path), By(now, x => x.Exe), By(net, x => x.Exe));
        return [.. l.Select(e => new InstalledApp(e.Id, e.Name, e.Folder, e.Folder != null && sizes.TryGetValue(e.Folder, out var s) ? s : e.Estimate,
            e.Folder != null && u[e.Folder].Any() ? u[e.Folder].Max(x => x.At) : null, e.At, e.Folder == null ? 0 : n[e.Folder].Sum(x => x.Memory), e.Folder == null ? 0 : (int)Math.Round(n[e.Folder].Sum(x => x.Cpu)), e.Folder == null ? 0 : i[e.Folder].Sum(x => x.Bytes), Sites.Of(e.Name, e.Site))).OrderBy(a => a.Name, StringComparer.OrdinalIgnoreCase)];
    }

    // ---- when an app was last opened

    static List<(string Path, DateTime At)> Used()
    {
        var l = new List<(string, DateTime)>();
        using (var k = Reg.Open(Registry.CurrentUser, @"Software\Microsoft\Windows\CurrentVersion\Explorer\UserAssist"))
            foreach (var g in k == null ? [] : Reg.Keys(k))
            {
                using var c = Reg.Open(k!, g + @"\Count");
                foreach (var n in c == null ? [] : Reg.Values(c)) if (c!.GetValue(n) is byte[] b && LastUse.UserAssist(n, b) is { } u) l.Add(u);
            }
        var drives = Drives();
        using (var k = Reg.Open(Registry.LocalMachine, @"SYSTEM\CurrentControlSet\Services\bam\State\UserSettings"))
            foreach (var who in k == null ? [] : Reg.Keys(k))
            {
                using var c = Reg.Open(k!, who);
                foreach (var n in c == null ? [] : Reg.Values(c)) if (c!.GetValue(n) is byte[] { Length: >= 8 } b && Letter(n, drives) is { } p && BitConverter.ToInt64(b) is > 0 and var t) l.Add((p, DateTime.FromFileTimeUtc(t)));
            }
        return l;
    }

    /// Windows writes some paths with the name of the disk: \Device\HarddiskVolume3\…
    static List<(string Device, string Drive)> Drives()
    {
        var l = new List<(string, string)>();
        foreach (var d in DriveInfo.GetDrives()) { var b = new StringBuilder(260); if (QueryDosDevice(d.Name[..2], b, b.Capacity) > 0) l.Add((b.ToString(), d.Name[..2])); }
        return l;
    }
    static string? Letter(string p, List<(string Device, string Drive)> l) => p.Length > 2 && p[1] == ':' ? p : l.FirstOrDefault(d => WinPath.IsUnder(p, d.Device)) is { Drive: { } c } d2 ? c + p[d2.Device.Length..] : null;
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, EntryPoint = "QueryDosDeviceW")] static extern int QueryDosDevice(string drive, StringBuilder device, int size);

    // ---- right now

    static List<(string Exe, long Memory, double Cpu)> Now()
    {
        var first = Look();
        var clock = Stopwatch.StartNew();
        Thread.Sleep(400);
        return [.. Look().Select(p => (p.Value.Exe, p.Value.Memory, first.TryGetValue(p.Key, out var b) ? Math.Max(0, (p.Value.Time - b.Time) / clock.Elapsed / Environment.ProcessorCount * 100) : 0))];
    }
    static Dictionary<int, (string Exe, long Memory, TimeSpan Time)> Look()
    {
        var l = new Dictionary<int, (string, long, TimeSpan)>();
        foreach (var p in Process.GetProcesses())
            using (p)
                try { if (p.MainModule?.FileName is { } f) l[p.Id] = (f, p.WorkingSet64, p.TotalProcessorTime); }
                catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException or NotSupportedException) { } // protected, or just closed
        return l;
    }

    /// The last 30 days, as Windows counted it for its own Data usage page.
    static List<(string Exe, long Bytes)> Net()
    {
        try
        {
            var drives = Drives();
            var states = new NetworkUsageStates { Roaming = TriStates.DoNotCare, Shared = TriStates.DoNotCare };
            return [.. NetworkInformation.GetConnectionProfiles().SelectMany(p => { try { return p.GetAttributedNetworkUsageAsync(DateTimeOffset.Now.AddDays(-30), DateTimeOffset.Now, states).AsTask().WaitAsync(TimeSpan.FromSeconds(10)).GetAwaiter().GetResult(); } catch (Exception e) when (e is COMException or TimeoutException or ArgumentException or UnauthorizedAccessException) { return []; } })
                .Select(u => (Letter(u.AttributionId ?? "", drives) ?? "", (long)(u.BytesSent + u.BytesReceived))).Where(u => u.Item1 != "")];
        }
        catch (Exception e) when (e is COMException or TypeLoadException or UnauthorizedAccessException) { return []; }
    }

    // ---- uninstall

    static bool Listed(string id) { var (root, path) = Place(id); using var k = Reg.Open(root, path + @"\" + id[(id.IndexOf('|') + 1)..]); return k != null; }

    /// Opens the app's own uninstaller and waits for it. False when the app is still there, such as when it was cancelled.
    public static bool Uninstall(string id)
    {
        var a = Entries().FirstOrDefault(e => e.Id == id) ?? throw new InvalidOperationException("This app is no longer installed");
        if (AppRules.Steam(a.Uninstall) is { } steam) Tool.Open(steam); // through Explorer, so Steam does not start as administrator
        else
        {
            var (exe, args) = AppRules.Command(Environment.ExpandEnvironmentVariables(a.Uninstall));
            try { using var p = Process.Start(new ProcessStartInfo(exe, args) { UseShellExecute = true }); p?.WaitForExit(TimeSpan.FromMinutes(30)); }
            catch (System.ComponentModel.Win32Exception) { throw new InvalidOperationException("Its uninstaller could not be opened. Try it in Windows Settings, under Apps."); }
        }
        // Many uninstallers hand over to a copy of themselves in Temp and exit at once.
        for (var i = 0; Listed(id) && (i < 20 || i < 1800 && Handed()); i++) Thread.Sleep(1000);
        return !Listed(id);
    }
    static bool Handed() => Process.GetProcesses().Any(q => { using (q) return new[] { "Un_", "Au_", "_iu", "_unins" }.Any(n => q.ProcessName.StartsWith(n, StringComparison.OrdinalIgnoreCase)); });
}
