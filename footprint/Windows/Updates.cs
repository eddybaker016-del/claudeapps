using System.Runtime.InteropServices;
using System.Text.Json;
using Footprint.Core;

namespace Footprint.Windows;

/// App updates through winget and driver updates through Windows Update.
public static class Updates
{
    static readonly string winget = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), @"Microsoft\WindowsApps\winget.exe");
    /// Windows makes this one as a link of its own kind. An ordinary file with that name was put there by something else.
    public static bool HasWinget => Files.Safe(() => File.GetAttributes(winget).HasFlag(FileAttributes.ReparsePoint), false);

    public static List<AppUpdate> Apps()
    {
        if (!HasWinget) return [];
        var (code, text) = Tool.Run(winget, "upgrade --accept-source-agreements --disable-interactivity", TimeSpan.FromMinutes(4));
        if (code == null) throw new InvalidOperationException("Windows took too long to look for app updates. Try again later.");
        var l = Winget.Read(text);
        return l.Any(u => u.Id.EndsWith('…')) ? Winget.Complete(l, FullIds()) : l;
    }

    static List<string> FullIds()
    {
        var f = Path.Combine(Data.Folder, "apps.json");
        try
        {
            Tool.Run(winget, $"export -o \"{f}\" --accept-source-agreements --disable-interactivity", TimeSpan.FromMinutes(2));
            if (!File.Exists(f)) return [];
            using var d = JsonDocument.Parse(File.ReadAllText(f));
            return [.. d.RootElement.GetProperty("Sources").EnumerateArray().SelectMany(s => s.GetProperty("Packages").EnumerateArray()).Select(p => p.GetProperty("PackageIdentifier").GetString()!)];
        }
        catch (Exception e) when (e is JsonException or KeyNotFoundException) { return []; }
        finally { File.Delete(f); }
    }

    /// Null when it was updated, else why not.
    public static string? Install(AppUpdate u)
    {
        if (u.Id.Contains('"')) return "It has an unusual name.";
        var (code, _) = Tool.Run(winget, $"upgrade --id \"{u.Id}\" --exact --silent --accept-package-agreements --accept-source-agreements --disable-interactivity", TimeSpan.FromMinutes(30));
        return code is { } c ? Winget.Why(c) : "It took more than half an hour, so it was stopped.";
    }

    /// Asks Windows Update for drivers made for exactly the parts in this PC. Installs nothing.
    public static List<DriverUpdate> Drivers()
    {
        dynamic session = Activator.CreateInstance(Type.GetTypeFromProgID("Microsoft.Update.Session") ?? throw new InvalidOperationException("Windows Update is not on this PC"))!;
        session.ClientApplicationID = "Footprint";
        dynamic searcher = session.CreateUpdateSearcher();
        var l = new Dictionary<string, DriverUpdate>();
        foreach (var q in new[] { "IsInstalled=0 and Type='Driver'", "IsInstalled=0 and Type='Driver' and DeploymentAction='OptionalInstallation'" })
            try { foreach (dynamic u in searcher.Search(q).Updates) l[(string)u.Identity.UpdateID] = new((string)u.Identity.UpdateID, (string)u.Title, (string?)u.DriverHardwareID ?? "", (string?)u.DriverModel ?? "", (DateTime)u.DriverVerDate); }
            catch (COMException) when (q.Contains("Optional")) { } // the first question found the rest
            catch (COMException) { throw new InvalidOperationException("Windows Update did not answer. Check your internet, then try again."); }
        return [.. l.Values];
    }

    public static bool Installing()
    {
        try { dynamic i = Activator.CreateInstance(Type.GetTypeFromProgID("Microsoft.Update.Installer")!)!; return i.IsBusy; }
        catch (Exception e) when (e is COMException or ArgumentNullException) { return false; }
    }

    /// Looks for both and remembers them. One that fails keeps what was known, and says so.
    public static string? Check(StateFile state)
    {
        var apps = Task.Run(Apps);
        var drivers = Task.Run(Drivers);
        string? why = null;
        try { apps.Wait(); } catch (AggregateException e) { why = e.InnerException!.Message; }
        try { drivers.Wait(); } catch (AggregateException e) { why = e.InnerException!.Message; }
        state.Change(s =>
        {
            if (apps.IsCompletedSuccessfully) s.Apps = apps.Result;
            if (drivers.IsCompletedSuccessfully) s.Drivers = drivers.Result;
            if (why == null) s.Checked = DateTime.UtcNow;
        });
        return why;
    }
}
