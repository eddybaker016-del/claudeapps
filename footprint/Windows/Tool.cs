using System.Diagnostics;
using System.Management;
using System.Text;

namespace Footprint.Windows;

/// Runs Windows' own tools and asks Windows questions.
public static class Tool
{
    public static string System32(string exe) => Path.Combine(Environment.SystemDirectory, exe);

    /// Waits for a tool without showing its window. The code is null when it took too long and was stopped.
    public static (int? Code, string Text) Run(string exe, string args, TimeSpan max)
    {
        using var p = new Process { StartInfo = new(exe, args) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true, RedirectStandardOutput = true, StandardOutputEncoding = Encoding.UTF8, WorkingDirectory = Environment.SystemDirectory } };
        p.Start();
        p.StandardInput.Close();
        var text = p.StandardOutput.ReadToEndAsync();
        if (!p.WaitForExit(max)) { try { p.Kill(true); } catch (InvalidOperationException) { } return (null, ""); }
        return (p.ExitCode, text.Wait(5000) ? text.Result : ""); // something it started may still hold the text open
    }

    /// Opens a page or an app as the person would, not as administrator.
    public static void Open(string what) => Process.Start(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "explorer.exe"), $"\"{what}\"")?.Dispose();

    public static bool Running(params string[] names) => names.Any(n => { var l = Process.GetProcessesByName(n); foreach (var p in l) p.Dispose(); return l.Length > 0; });

    public static List<ManagementBaseObject> Ask(string query, string where = @"root\cimv2")
    {
        try { using var q = new ManagementObjectSearcher(where, query); using var r = q.Get(); return [.. r.Cast<ManagementBaseObject>()]; }
        catch (Exception e) when (e is ManagementException or System.Runtime.InteropServices.COMException or UnauthorizedAccessException) { return []; } // this PC can't tell
    }
    public static string Text(this ManagementBaseObject o, string name) => o[name]?.ToString()?.Trim() ?? "";
    public static long Number(this ManagementBaseObject o, string name) => o[name] is { } v ? Convert.ToInt64(v) : 0;
}
