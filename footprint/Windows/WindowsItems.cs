using System.Diagnostics;
using System.ServiceProcess;
using System.Text.Json;
using Footprint.Core;
using Microsoft.Win32;

namespace Footprint.Windows;

/// Saves, deletes and restores registry keys, services, startup entries and scheduled tasks.
public sealed class WindowsItems : ISystemItems
{
    const string Services = @"SYSTEM\CurrentControlSet\Services\";
    sealed record Value(RegistryValueKind Kind, string Text);

    static (RegistryKey Root, string Sub) Split(string path)
    {
        var i = path.IndexOf('\\');
        return (path[..i] switch { "HKLM" => Registry.LocalMachine, "HKU" => Registry.Users, _ => throw new InvalidOperationException("Unknown registry root") }, path[(i + 1)..]);
    }
    static string TaskFile(string name) => Path.Combine(Environment.SystemDirectory, "Tasks") + name;

    public bool Exists(Item x)
    {
        if (x.Kind == ItemKind.Task) return File.Exists(TaskFile(x.Path));
        if (x.Kind == ItemKind.Service) { using var s = Registry.LocalMachine.OpenSubKey(Services + x.Path); return s != null; }
        var (root, sub) = Split(x.Path);
        if (x.Kind == ItemKind.Startup) { using var r = root.OpenSubKey(WinPath.Parent(sub)!); return r?.GetValue(WinPath.Name(sub)) != null; }
        using var k = root.OpenSubKey(sub);
        return k != null;
    }

    public string Export(Item x)
    {
        if (x.Kind == ItemKind.Task) return File.ReadAllText(TaskFile(x.Path));
        if (x.Kind == ItemKind.Startup)
        {
            var (root, sub) = Split(x.Path);
            using var r = root.OpenSubKey(WinPath.Parent(sub)!) ?? throw new InvalidOperationException("Startup entry is gone");
            var n = WinPath.Name(sub);
            return JsonSerializer.Serialize(new Value(r.GetValueKind(n), r.GetValue(n, "", RegistryValueOptions.DoNotExpandEnvironmentNames)!.ToString()!));
        }
        var f = Path.GetTempFileName();
        try { Run("reg.exe", "export", x.Kind == ItemKind.Service ? @"HKLM\" + Services + x.Path : x.Path, f, "/y"); return File.ReadAllText(f); }
        finally { File.Delete(f); }
    }

    public void Delete(Item x)
    {
        if (x.Kind == ItemKind.Task) { Run("schtasks.exe", "/Delete", "/TN", x.Path, "/F"); return; }
        if (x.Kind == ItemKind.Service)
        {
            using (var c = new ServiceController(x.Path))
                if (c.Status != ServiceControllerStatus.Stopped && c.CanStop) { c.Stop(); try { c.WaitForStatus(ServiceControllerStatus.Stopped, TimeSpan.FromSeconds(20)); } catch (System.ServiceProcess.TimeoutException) { } }
            Run("sc.exe", "delete", x.Path);
            return;
        }
        var (root, sub) = Split(x.Path);
        if (x.Kind == ItemKind.Startup) { using var r = root.OpenSubKey(WinPath.Parent(sub)!, true); r?.DeleteValue(WinPath.Name(sub), false); return; }
        if (!Rules.SafeRegistry(x.Path)) throw new InvalidOperationException("Belongs to Windows");
        root.DeleteSubKeyTree(sub, false);
    }

    public void Restore(Item x, string saved)
    {
        if (x.Kind == ItemKind.Startup)
        {
            var (root, sub) = Split(x.Path);
            var v = JsonSerializer.Deserialize<Value>(saved)!;
            using var r = root.CreateSubKey(WinPath.Parent(sub)!);
            r.SetValue(WinPath.Name(sub), v.Text, v.Kind);
            return;
        }
        var f = Path.GetTempFileName();
        try
        {
            File.WriteAllText(f, saved, System.Text.Encoding.Unicode);
            if (x.Kind == ItemKind.Task) Run("schtasks.exe", "/Create", "/TN", x.Path, "/XML", f, "/F");
            else Run("reg.exe", "import", f); // a restored service runs again after the next restart
        }
        finally { File.Delete(f); }
    }

    /// The service only runs when its program asks for it.
    public static void SetServiceManual(string name) => Run("sc.exe", "config", name, "start=", "demand");
    public static void DisableTask(string name) => Run("schtasks.exe", "/Change", "/TN", name, "/DISABLE");

    static void Run(string exe, params string[] args)
    {
        var i = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, exe)) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardError = true, RedirectStandardOutput = true };
        foreach (var a in args) i.ArgumentList.Add(a);
        using var p = Process.Start(i)!;
        var err = p.StandardError.ReadToEndAsync();
        var std = p.StandardOutput.ReadToEndAsync();
        p.WaitForExit();
        if (p.ExitCode != 0) throw new InvalidOperationException($"{exe}: {(err.Result + std.Result).Trim()}");
    }
}
