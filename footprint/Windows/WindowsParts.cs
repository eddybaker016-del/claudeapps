using System.Diagnostics;
using System.Globalization;
using System.Management;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using Footprint.Core;

namespace Footprint.Windows;

public sealed record PartRow(string Name, string Note, string Id, string Tag);

/// Everything Windows itself has on this PC. Only reads.
public sealed class WindowsParts
{
    static readonly string drive = Path.GetPathRoot(Environment.SystemDirectory)!, windows = Environment.GetFolderPath(Environment.SpecialFolder.Windows);
    static readonly string[] places = [windows, drive + @"Program Files\WindowsApps", drive + @"ProgramData\Microsoft", drive + "Windows.old", drive + "Recovery", drive + "hiberfil.sys", drive + "pagefile.sys", drive + "swapfile.sys"];
    readonly Lock gate = new();
    FolderTree? tree;
    DateTime read;
    bool busy;

    // ---- folders

    /// Answers right away. While the sizes are still being added up, Busy is true and the numbers grow.
    public (FolderView View, bool Busy) Folder(string? dir)
    {
        FolderTree t;
        lock (gate)
        {
            if (!busy && (tree == null || DateTime.UtcNow - read > TimeSpan.FromMinutes(10)))
            {
                var next = new FolderTree(places);
                busy = true;
                tree ??= next; // an older list stays in use until the new one is complete
                new Thread(() =>
                {
                    try { next.Scan(default); }
                    finally { lock (gate) (tree, read, busy) = (next, DateTime.UtcNow, false); }
                }) { IsBackground = true, Priority = ThreadPriority.BelowNormal, Name = "Windows folders" }.Start();
            }
            t = tree!;
            return (t.Open(dir) ?? throw new InvalidOperationException("This folder is gone, or is not a part of Windows"), busy);
        }
    }
    /// The list of folders takes memory, so it goes when nobody looked for a while.
    public void Forget() { lock (gate) if (!busy && DateTime.UtcNow - read > TimeSpan.FromMinutes(10)) tree = null; }

    // ---- lists

    public static List<PartRow> List(string part) => [.. (part switch
    {
        "apps" => Apps(), "features" => Features(), "services" => Services(), "startup" => Startup(), "tasks" => Tasks(), "updates" => Updates(),
        _ => throw new InvalidOperationException("Unknown part of Windows")
    }).OrderBy(r => part == "updates" ? "" : r.Name, StringComparer.CurrentCultureIgnoreCase)];

    static IEnumerable<PartRow> Apps()
    {
        var json = PowerShell("ConvertTo-Json -Compress -InputObject @(Get-AppxPackage -AllUsers | Where-Object { $_.Publisher -match 'Microsoft' } | ForEach-Object { [pscustomobject]@{ n = $_.Name; f = [bool]$_.IsFramework } })");
        if (json.Trim() is not { Length: > 0 } j) throw new InvalidOperationException("Windows did not give its list of apps");
        using var d = JsonDocument.Parse(j);
        return d.RootElement.EnumerateArray().Select(e => (Id: e.GetProperty("n").GetString() ?? "", Part: e.GetProperty("f").GetBoolean())).DistinctBy(a => a.Id, StringComparer.OrdinalIgnoreCase)
            .Select(a => Guid.TryParse(a.Id, out _) ? new PartRow("Small part of Windows", "It has no name of its own", a.Id, "Part") : WindowsNames.App(a.Id) is var (name, note) ? new PartRow(name, note, a.Id, a.Part ? "Part" : "") : throw new UnreachableException()).ToList();
    }

    static IEnumerable<PartRow> Features() => Ask("SELECT Name, Caption, InstallState FROM Win32_OptionalFeature WHERE InstallState < 3")
        .Select(o => new PartRow(Text(o, "Caption") is { Length: > 0 } c ? c : Text(o, "Name"), "", Text(o, "Name"), Text(o, "InstallState") == "1" ? "On" : "Off"));

    static IEnumerable<PartRow> Services() => Ask("SELECT Name, DisplayName, Description, State, PathName FROM Win32_Service")
        .Where(o => WindowsNames.Exe(Text(o, "PathName")) is var exe && (WinPath.IsUnder(exe, windows) || WinPath.Has(exe, @"\Windows Defender\")) && Microsoft(exe))
        .Select(o => new PartRow(Text(o, "DisplayName"), Text(o, "Description"), Text(o, "Name"), Text(o, "State") == "Running" ? "Running" : ""));

    static IEnumerable<PartRow> Startup() => StartupList.All().Where(s => Environment.ExpandEnvironmentVariables(s.Command).TrimStart('"') is var c && (WinPath.IsUnder(c, windows) || WinPath.Has(c, @"\Windows Defender\")))
        .Select(s => new PartRow(s.Name == "SecurityHealth" ? "Windows Security" : s.Name, s.Name == "SecurityHealth" ? "The shield next to the clock" : "", s.Command, s.On ? "On" : "Off"));

    static IEnumerable<PartRow> Tasks()
    {
        var all = Path.Combine(Environment.SystemDirectory, "Tasks");
        foreach (var f in Directory.EnumerateFiles(Path.Combine(all, "Microsoft"), "*", new System.IO.EnumerationOptions { RecurseSubdirectories = true, IgnoreInaccessible = true }))
        {
            string xml;
            try { xml = File.ReadAllText(f); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { continue; }
            var (note, on) = WindowsNames.Task(xml);
            yield return new(Path.GetFileName(f), Resource(note), f[all.Length..], on ? "" : "Off");
        }
    }

    static IEnumerable<PartRow> Updates() => Ask("SELECT HotFixID, Description, InstalledOn FROM Win32_QuickFixEngineering")
        .Select(o => (Row: o, At: DateTime.TryParse(Text(o, "InstalledOn"), CultureInfo.InvariantCulture, out var d) ? d : (DateTime?)null)).OrderByDescending(x => x.At)
        .Select(x => new PartRow(Text(x.Row, "HotFixID"), Text(x.Row, "Description") switch { "Security Update" => "Security update", "Update" => "Update", var t => t }, "", x.At?.ToString("MMM d, yyyy", CultureInfo.InvariantCulture) ?? ""));

    // ---- asking Windows

    static string Text(ManagementBaseObject o, string name) => o[name]?.ToString()?.Trim() ?? "";
    static List<ManagementBaseObject> Ask(string query) { using var q = new ManagementObjectSearcher(query); using var r = q.Get(); return [.. r.Cast<ManagementBaseObject>()]; }

    static readonly Dictionary<string, bool> made = new(StringComparer.OrdinalIgnoreCase);
    static bool Microsoft(string exe)
    {
        lock (made)
        {
            if (made.TryGetValue(exe, out var m)) return m;
            try { return made[exe] = FileVersionInfo.GetVersionInfo(exe).CompanyName?.Contains("Microsoft") == true; }
            catch (Exception e) when (e is IOException or ArgumentException) { return false; }
        }
    }

    [DllImport("shlwapi.dll", CharSet = CharSet.Unicode)] static extern int SHLoadIndirectString(string source, StringBuilder text, int size, nint none);
    /// Windows writes many descriptions as "text 600 in this DLL": $(@%SystemRoot%\System32\x.dll,-600)
    static string Resource(string s)
    {
        if (!s.StartsWith("$(@")) return s;
        var b = new StringBuilder(2048);
        return SHLoadIndirectString(Environment.ExpandEnvironmentVariables(s[2..].TrimEnd(')')), b, b.Capacity, 0) == 0 ? b.ToString() : "";
    }

    /// Windows' own PowerShell with only Windows' own modules, so nothing from the person's folders runs as administrator.
    public static ProcessStartInfo PowerShellStart(string script)
    {
        var home = Path.Combine(Environment.SystemDirectory, @"WindowsPowerShell\v1.0");
        var p = new ProcessStartInfo(Path.Combine(home, "powershell.exe")) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true, RedirectStandardOutput = true, StandardOutputEncoding = Encoding.UTF8, WorkingDirectory = home };
        foreach (var a in new[] { "-NoProfile", "-NonInteractive", "-EncodedCommand", Convert.ToBase64String(Encoding.Unicode.GetBytes("$ProgressPreference='SilentlyContinue';[Console]::OutputEncoding=New-Object Text.UTF8Encoding $false;" + script)) }) p.ArgumentList.Add(a);
        p.Environment["PSModulePath"] = Path.Combine(home, "Modules");
        return p;
    }
    static string PowerShell(string script)
    {
        using var p = Process.Start(PowerShellStart(script))!;
        p.StandardInput.Close();
        var text = p.StandardOutput.ReadToEnd();
        p.WaitForExit();
        return text;
    }
}
