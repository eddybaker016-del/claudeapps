using System.Diagnostics;
using Footprint.Core;

namespace Footprint.Windows;

public static class OwnUninstaller
{
    /// Runs the program's own uninstaller and waits for it. False if it did not finish, such as when it was cancelled.
    public static bool Run(TrackedProgram p, bool silent = false)
    {
        var key = new Item(ItemKind.Registry, p.UninstallKey, "", DateTime.UtcNow);
        var sys = new WindowsItems();
        if (p.UninstallCommand == "" || p.UninstallKey == "" || !sys.Exists(key)) return true; // has none, or already uninstalled
        var (exe, args) = Rules.SplitCommand(Environment.ExpandEnvironmentVariables(p.UninstallCommand), File.Exists);
        if (silent) args += WinPath.Name(exe).StartsWith("msiexec", StringComparison.OrdinalIgnoreCase) ? " /qn" : " /S";
        try { using var u = Process.Start(new ProcessStartInfo(exe, args) { UseShellExecute = true }); u?.WaitForExit(); }
        catch (System.ComponentModel.Win32Exception) { return false; }
        // Many uninstallers hand over to a copy of themselves in Temp and exit at once. Wait while such a copy runs.
        for (var i = 0; sys.Exists(key) && (i < 20 || (i < 900 && Handed())); i++) Thread.Sleep(1000);
        if (sys.Exists(key)) return false;
        Thread.Sleep(3000);
        return true;
    }

    static bool Handed() => Process.GetProcesses().Any(q => { using (q) return q.ProcessName.StartsWith("Un_", StringComparison.OrdinalIgnoreCase) || q.ProcessName.StartsWith("Au_", StringComparison.OrdinalIgnoreCase) || q.ProcessName.StartsWith("_iu14D2N", StringComparison.OrdinalIgnoreCase); });
}
