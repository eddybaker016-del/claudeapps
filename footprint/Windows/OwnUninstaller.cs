using System.Diagnostics;
using Footprint.Core;

namespace Footprint.Windows;

public static class OwnUninstaller
{
    /// Runs the program's own uninstaller and waits for it. False if it did not finish, such as when it was cancelled there or the wait was stopped.
    public static bool Run(TrackedProgram p, CancellationToken stop, bool silent = false)
    {
        var key = new Item(ItemKind.Registry, p.UninstallKey, Origin.Setup, "", DateTime.UtcNow);
        var sys = new WindowsItems();
        if (p.UninstallKey == "" || !sys.Exists(key)) return true; // has none, or was uninstalled already
        // The registry knows best: an update may have changed the command.
        var (root, sub) = Reg.Split(p.UninstallKey);
        string command;
        using (var k = Reg.Open(root, sub)) command = k == null ? "" : Reg.Text(k, "UninstallString");
        if (command == "") command = p.UninstallCommand;
        if (command == "") return true;
        var (exe, args) = Rules.SplitCommand(Environment.ExpandEnvironmentVariables(command), File.Exists);
        if (silent) args += Rules.IsMsi(exe + (exe.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ? "" : ".exe")) ? " /qn" : " /S";
        try
        {
            using var u = Process.Start(new ProcessStartInfo(exe, args) { UseShellExecute = true });
            u?.WaitForExitAsync(stop).GetAwaiter().GetResult();
        }
        catch (System.ComponentModel.Win32Exception) { return false; }
        catch (OperationCanceledException) { return false; }
        // Many uninstallers hand over to a copy of themselves in Temp and exit at once. Wait while such a copy runs.
        for (var i = 0; sys.Exists(key) && (i < 20 || Handed()); i++) if (stop.WaitHandle.WaitOne(1000)) return false;
        if (sys.Exists(key)) return false;
        stop.WaitHandle.WaitOne(3000);
        return true;
    }

    static bool Handed() => Process.GetProcesses().Any(q => { using (q) return new[] { "Un_", "Au_", "_iu14D2N" }.Any(n => q.ProcessName.StartsWith(n, StringComparison.OrdinalIgnoreCase)); });
}
