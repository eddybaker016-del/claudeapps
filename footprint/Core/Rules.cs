using System.Text.RegularExpressions;

namespace Footprint.Core;

public static partial class Rules
{
    [GeneratedRegex(@"(^|[^a-z])(setup|install|installer)([^a-z]|$)|setup\.exe$|installer\.exe$|^msiexec\.exe$", RegexOptions.IgnoreCase)]
    private static partial Regex InstallerName();
    [GeneratedRegex(@"^(unins\d*|uninst(all(er)?)?|.*uninstall(er)?|au_|un_[a-z])\.exe$", RegexOptions.IgnoreCase)]
    private static partial Regex UninstallerName();

    public static bool IsUninstaller(string exe) => UninstallerName().IsMatch(WinPath.Name(exe));

    /// A program file started from a download or temp folder, or one that calls itself a setup.
    public static bool IsInstaller(string exe)
    {
        if (IsUninstaller(exe)) return false;
        if (WinPath.IsUnder(exe, @"C:\Windows") && !WinPath.Has(exe, @"\Temp\")) return WinPath.Name(exe).Equals("msiexec.exe", StringComparison.OrdinalIgnoreCase);
        return InstallerName().IsMatch(WinPath.Name(exe)) || WinPath.Has(exe, @"\Downloads\");
    }

    /// Splits an uninstall command into program and arguments. Many have spaces but no quotes.
    public static (string Exe, string Args) SplitCommand(string cmd, Func<string, bool> exists)
    {
        cmd = cmd.Trim();
        string exe, args;
        if (cmd.StartsWith('"') && cmd.IndexOf('"', 1) is > 0 and var q) (exe, args) = (cmd[1..q], cmd[(q + 1)..].Trim());
        else
        {
            var at = -1;
            for (var i = cmd.IndexOf(".exe", StringComparison.OrdinalIgnoreCase); i >= 0 && at < 0; i = cmd.IndexOf(".exe", i + 4, StringComparison.OrdinalIgnoreCase))
                if (i + 4 == cmd.Length || cmd[i + 4] == ' ') if (exists(cmd[..(i + 4)]) || !cmd.Contains('\\')) at = i + 4;
            if (at < 0) at = cmd.IndexOf(' ') is > 0 and var sp ? sp : cmd.Length;
            (exe, args) = (cmd[..at], cmd[at..].Trim());
        }
        // Windows Installer entries often say /I (repair or change) where removing needs /X.
        if (WinPath.Name(exe).StartsWith("msiexec", StringComparison.OrdinalIgnoreCase)) args = Regex.Replace(args, @"/I\s*(?=\{)", "/X", RegexOptions.IgnoreCase);
        return (exe, args);
    }

    static readonly string[] noise = [@"\$Recycle.Bin\", @"\System Volume Information\", @"\Windows\Prefetch\", @"\Windows\Logs\", @"\Windows\SoftwareDistribution\",
        @"\Windows\System32\config\", @"\Windows\System32\LogFiles\", @"\Windows\System32\sru\", @"\Windows\System32\winevt\", @"\Windows\appcompat\",
        @"\Windows\ServiceState\", @"\Microsoft\Windows\Recent\", @"\Microsoft\Windows\WER\", @"\Microsoft\Windows\INetCache\", @"\ProgramData\Microsoft\Windows Defender\",
        @"\ProgramData\USOShared\", @"\CrashDumps\", @"\AppData\Local\Microsoft\Windows\", @"\Windows\System32\Tasks\"];
    public static bool IsNoise(string path) => noise.Any(n => WinPath.Has(path, n)) || WinPath.Ext(path) == ".etl" || WinPath.Name(path).StartsWith("ntuser.dat", StringComparison.OrdinalIgnoreCase);

    static readonly string[] libs = [".dll", ".ocx", ".sys", ".cpl", ".ax", ".drv"];
    public static ItemKind KindOf(string path) =>
        WinPath.Has(path, @"\Start Menu\Programs\Startup\") ? ItemKind.Startup : libs.Contains(WinPath.Ext(path)) ? ItemKind.Dll : ItemKind.File;

    /// Folders with things people make themselves: never deleted, only shown.
    static readonly string[] personal = ["Documents", "Desktop", "Pictures", "Music", "Videos", "Downloads", "Saved Games", "OneDrive"];
    static readonly string[] saves = [@"\Saves\", @"\Save\", @"\SaveGames\", @"\SavedGames\", @"\savegame\", @"\WTF\"];

    /// Why this item must be kept, or null if it may be deleted.
    public static string? Protect(Item x, int owners)
    {
        if (x.Replaced) return "It was already there before";
        if (owners > 1) return "Other programs use it too";
        if (x.Kind is ItemKind.Registry) return SafeRegistry(x.Path) ? null : "Belongs to Windows";
        if (x.Kind is ItemKind.Service or ItemKind.Task || (x.Kind is ItemKind.Startup && x.Path.StartsWith("HK"))) return null;
        var p = WinPath.Norm(x.Path);
        if (p.Length < 4 || p[1] != ':' || p.Contains(@"\..")) return "Unusual path";
        if (WinPath.IsUnder(p, @"C:\Windows") && !WinPath.IsUnder(p, @"C:\Windows\Temp")) return "Inside the Windows folder";
        if (WinPath.Has(p, @"\Common Files\")) return "Shared between programs";
        var s = p.Split('\\');
        if (s.Length > 4 && s[1].Equals("Users", StringComparison.OrdinalIgnoreCase) && personal.Contains(s[3], StringComparer.OrdinalIgnoreCase)) return "In your own folders";
        if (saves.Any(f => WinPath.Has(p, f))) return "Your saves and settings";
        return null;
    }

    /// Only keys clearly made for one program. Whole branches such as HKLM\Software\Microsoft are off limits.
    public static bool SafeRegistry(string key)
    {
        var s = key.Split('\\').ToList();
        if (s.Count < 3 || s[0] is not ("HKLM" or "HKU" or "HKCU")) return false;
        s.RemoveAt(0);
        if (key.StartsWith("HKU")) s.RemoveAt(0); // the user's SID
        if (s.Count < 2 || !s[0].Equals("Software", StringComparison.OrdinalIgnoreCase)) return false;
        s.RemoveAt(0);
        if (s[0].Equals("WOW6432Node", StringComparison.OrdinalIgnoreCase)) s.RemoveAt(0);
        if (s.Count == 0) return false;
        var rest = string.Join('\\', s) + "\\";
        if (s[0].Equals("Classes", StringComparison.OrdinalIgnoreCase)) return s.Count > 1 && !(s.Count == 2 && s[1].ToLowerInvariant() is "clsid" or "interface" or "typelib" or "appid" or "*" or "directory" or "folder" or "drive" or "wow6432node");
        if (s[0].ToLowerInvariant() is "microsoft" or "policies" or "registeredapplications")
            return new[] { @"Microsoft\Windows\CurrentVersion\Uninstall\", @"Microsoft\Windows\CurrentVersion\App Paths\" }
                .Any(ok => rest.StartsWith(ok, StringComparison.OrdinalIgnoreCase) && rest.Length > ok.Length);
        return true;
    }
}
