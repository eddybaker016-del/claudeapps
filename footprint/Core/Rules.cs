using System.Net;
using System.Net.Sockets;
using System.Text.RegularExpressions;

namespace Footprint.Core;

/// What counts as a setup, whose place a folder is, and what must never be deleted. Plain strings only.
public static partial class Rules
{
    const StringComparison Any = StringComparison.OrdinalIgnoreCase;
    static bool Is(string a, params string[] any) => any.Contains(a, StringComparer.OrdinalIgnoreCase);

    // ---- setups

    [GeneratedRegex(@"(^|[^a-z])(setup|install|installer)([^a-z]|$)|setup\.exe$|installer\.exe$|^msiexec\.exe$|^vc_?redist|^dxsetup|^dotnetfx|^windowsdesktop-runtime", RegexOptions.IgnoreCase)]
    private static partial Regex InstallerName();
    [GeneratedRegex(@"^(unins\d*|uninst(all(er)?)?|.*uninstall(er)?|au_|un_[a-z])\.exe$", RegexOptions.IgnoreCase)]
    private static partial Regex UninstallerName();

    public static bool IsUninstaller(string exe) => UninstallerName().IsMatch(WinPath.Name(exe));

    /// A program started from Downloads, or one that calls itself a setup.
    public static bool IsInstaller(string exe)
    {
        if (IsUninstaller(exe)) return false;
        if (WinPath.IsUnder(exe, @"C:\Windows") && !WinPath.Has(exe, @"\Temp\")) return Is(WinPath.Name(exe), "msiexec.exe");
        return InstallerName().IsMatch(WinPath.Name(exe)) || WinPath.Has(exe, @"\Downloads\") || WinPath.Has(exe, @"\ProgramData\Footprint\Run\");
    }

    /// Whether a program started by a setup does part of its work. A browser with a thank-you page, or the new program itself, does not.
    public static bool Joins(string exe, string setup, bool madeBySetup)
    {
        if (IsUninstaller(exe) || Is(WinPath.Name(exe), "explorer.exe", "notepad.exe", "wordpad.exe", "write.exe", "hh.exe")) return false;
        if (WinPath.IsUnder(exe, @"C:\Windows") || WinPath.Has(exe, @"\Temp\") || WinPath.Has(exe, @"\SquirrelTemp\")) return true;
        return IsInstaller(exe) || (!madeBySetup && WinPath.Parent(setup) is { Length: > 3 } home && WinPath.IsUnder(exe, home));
    }

    /// Programs that put other programs, games or addons on the PC for you.
    public static bool IsLauncher(string exe) => Is(WinPath.Name(exe), "steam.exe", "steamservice.exe", "curseforge.exe", "overwolf.exe", "wowup.exe", "battle.net.exe", "agent.exe", "epicgameslauncher.exe", "galaxyclient.exe");
    /// Programs you use to copy files yourself. Windows copies with dllhost after asking for permission.
    public static bool ByHand(string exe) => Is(WinPath.Name(exe), "explorer.exe", "dllhost.exe", "7zfm.exe", "7zg.exe", "winrar.exe", "bandizip.exe", "peazip.exe", "cmd.exe", "powershell.exe", "pwsh.exe", "robocopy.exe", "xcopy.exe");
    public static bool IsBrowser(string exe) => Is(WinPath.Name(exe), "chrome.exe", "msedge.exe", "firefox.exe", "brave.exe", "opera.exe", "vivaldi.exe", "arc.exe", "librewolf.exe", "waterfox.exe", "chromium.exe", "zen.exe", "duckduckgo.exe");
    public static bool HalfDownloaded(string path) => WinPath.Ext(path) is ".crdownload" or ".part" or ".partial" or ".tmp" or ".opdownload";
    /// Where a person saves things. The rest is where programs and Windows keep theirs.
    public static bool YourPlace(string path) => WinPath.Norm(path).Split('\\') is { Length: > 1 } s && !(IsProgramFiles(s[1]) || Is(s[1], "Windows", "ProgramData", "$Recycle.Bin") || (s.Length > 4 && Is(s[1], "Users") && Is(s[3], "AppData")));
    /// Updaters run setups all the time. Only one you started from your own files is worth saving.
    public static bool WorthKeeping(string setup) => IsMsi(setup) || !(WinPath.Has(setup, @"\Program Files\") || WinPath.Has(setup, @"\Program Files (x86)\") || WinPath.Has(setup, @"\ProgramData\") || WinPath.Has(setup, @"\AppData\") || WinPath.IsUnder(setup, @"C:\Windows"));
    public static bool IsMsi(string exe) => Is(WinPath.Name(exe), "msiexec.exe");

    [GeneratedRegex(@"visual c\+\+.*(redist|runtime)|\.net .*(runtime|framework|host)|desktop runtime|asp\.net core|webview2|directx|physx|openal|\bxna\b|vulkan runtime", RegexOptions.IgnoreCase)]
    private static partial Regex RuntimeName();
    /// Parts that many programs bring along. They never give an install its name.
    public static bool IsRuntime(string name) => RuntimeName().IsMatch(name);

    // Only dotted numbers and system types are a version: "Office 2019" and "Office 2021" are two programs.
    [GeneratedRegex(@"\(?\b(x64|x86|64-bit|32-bit|win64|amd64|arm64)\b\)?|\bv?\d+(\.\d+)+\S*|\bversion\b|[()]", RegexOptions.IgnoreCase)]
    private static partial Regex VersionPart();
    public static string PlainName(string name) => string.Join(' ', VersionPart().Replace(name, " ").Split([' ', '-', '_'], StringSplitOptions.RemoveEmptyEntries)).ToLowerInvariant();

    /// Splits an uninstall command into program and arguments. Many have spaces but no quotes.
    public static (string Exe, string Args) SplitCommand(string cmd, Func<string, bool> exists)
    {
        cmd = cmd.Trim();
        string exe, args;
        if (cmd.StartsWith('"') && cmd.IndexOf('"', 1) is > 0 and var q) (exe, args) = (cmd[1..q], cmd[(q + 1)..].Trim());
        else
        {
            var at = -1;
            for (var i = cmd.IndexOf(".exe", Any); i >= 0 && at < 0; i = cmd.IndexOf(".exe", i + 4, Any))
                if ((i + 4 == cmd.Length || cmd[i + 4] == ' ') && (!cmd[..i].Contains('\\') || exists(cmd[..(i + 4)]))) at = i + 4;
            if (at < 0) at = cmd.IndexOf(' ') is > 0 and var sp ? sp : cmd.Length;
            (exe, args) = (cmd[..at], cmd[at..].Trim());
        }
        // Windows Installer entries often say /I (repair or change) where removing needs /X.
        if (WinPath.Name(exe).StartsWith("msiexec", Any)) args = Regex.Replace(args, @"/I\s*(?=\{)", "/X", RegexOptions.IgnoreCase);
        return (exe, args);
    }

    [GeneratedRegex(@"<Command>(?<c>[^<]*)</Command>\s*(<Arguments>(?<a>[^<]*)</Arguments>)?", RegexOptions.IgnoreCase)]
    private static partial Regex TaskCommand();
    /// What a task starts, then everything else it says. Setups that forget quotes split C:\Program Files into a command and its arguments.
    public static string TaskText(string xml) => string.Concat(TaskCommand().Matches(xml).Select(m => WebUtility.HtmlDecode($"{m.Groups["c"].Value} {m.Groups["a"].Value}").Trim() + "\n")) + xml;

    // ---- places

    static readonly string[] noise = [@"\$Recycle.Bin\", @"\System Volume Information\", @"\Windows\Prefetch\", @"\Windows\Logs\", @"\Windows\SoftwareDistribution\",
        @"\Windows\System32\config\", @"\Windows\System32\LogFiles\", @"\Windows\System32\sru\", @"\Windows\System32\winevt\", @"\Windows\appcompat\",
        @"\Windows\ServiceState\", @"\Microsoft\Windows\Recent\", @"\Microsoft\Windows\WER\", @"\Microsoft\Windows\INetCache\", @"\ProgramData\Microsoft\Windows Defender\",
        @"\ProgramData\USOShared\", @"\CrashDumps\", @"\AppData\Local\Microsoft\Windows\", @"\Windows\System32\Tasks\",
        @"\steamapps\downloading\", @"\steamapps\temp\", @"\steamapps\shadercache\"];
    /// Files Windows itself writes all day.
    public static bool IsNoise(string path) => noise.Any(n => WinPath.Has(path, n)) || WinPath.Ext(path) == ".etl" || WinPath.Name(path).StartsWith("ntuser.dat", Any);
    public static bool IsTemp(string p) => WinPath.Has(p, @"\AppData\Local\Temp\") || WinPath.Has(p, @"\SquirrelTemp\") || WinPath.IsUnder(p, @"C:\Windows\Installer") || WinPath.IsUnder(p, @"C:\Windows\Temp");

    static readonly string[] libs = [".dll", ".ocx", ".sys", ".cpl", ".ax", ".drv"];
    public static ItemKind KindOf(string path) =>
        WinPath.Has(path, @"\Start Menu\Programs\Startup\") ? ItemKind.Startup : libs.Contains(WinPath.Ext(path)) ? ItemKind.Dll : ItemKind.File;
    /// A startup entry is either a registry value or a shortcut file.
    public static bool OnDisk(Item x) => x.Kind is ItemKind.File or ItemKind.Dll || (x.Kind == ItemKind.Startup && !x.Path.StartsWith("HK"));

    static bool IsProgramFiles(string s) => Is(s, "Program Files", "Program Files (x86)");
    static readonly string[] personal = ["Documents", "Desktop", "Pictures", "Music", "Videos", "Downloads", "Saved Games", "OneDrive"];

    /// A folder that holds many programs, or things of the user, so it can't stand for one program.
    public static bool Generic(string folder)
    {
        var s = WinPath.Norm(folder).TrimEnd('\\').Split('\\');
        if (s.Length < 2 || s[0].Length != 2 || s[0][1] != ':') return true;
        if (Is(s[1], "Windows") || personal.Contains(s[1], StringComparer.OrdinalIgnoreCase)) return true;
        if (Is(s[1], "Users"))
        {
            if (s.Length < 6 || !Is(s[3], "AppData")) return true;
            return s.Length == 6 && Is(s[5], "Programs", "Temp", "Microsoft", "Packages");
        }
        if (s.Length == 2) return IsProgramFiles(s[1]) || Is(s[1], "ProgramData", "Games", "Apps", "Programs", "Software", "SteamLibrary", "Tools", "Installers");
        return s.Length == 3 && (IsProgramFiles(s[1]) || Is(s[1], "ProgramData")) && Is(s[2], "Common Files", "Microsoft", "WindowsApps", "Package Cache", "InstallShield Installation Information");
    }

    /// Places where programs keep their own things. Anywhere else may be the user's work.
    public static bool AppPlace(string path, string folder)
    {
        var s = WinPath.Norm(path).Split('\\');
        if (s.Length > 2 && (IsProgramFiles(s[1]) || Is(s[1], "ProgramData"))) return true;
        if (s.Length > 5 && Is(s[1], "Users") && Is(s[3], "AppData")) return true;
        return !Generic(folder) && WinPath.IsUnder(path, folder);
    }

    /// A shortcut right on someone's desktop: the one thing setups put among your own files.
    public static bool DesktopShortcut(string path) => WinPath.Norm(path).Split('\\') is { Length: 5 } s && Is(s[1], "Users") && Is(s[3], "Desktop") && WinPath.Ext(path) is ".lnk" or ".url";

    static readonly string[] shared = [@"\Common Files\", @"\Package Cache\", @"\Program Files\dotnet\", @"\Program Files (x86)\dotnet\", @"\Microsoft\EdgeWebView\", @"\Microsoft\EdgeUpdate\", @"\Microsoft\EdgeCore\", @"\Microsoft\Edge\", @"\Google\GoogleUpdater\", @"\Google\Update\", @"\WindowsApps\", @"\Windows Kits\"];
    static readonly string[] saves = [@"\Saves\", @"\Save\", @"\SaveGames\", @"\SavedGames\", @"\savegame\", @"\Saved\", @"\WTF\", @"\userdata\", @"\AppData\LocalLow\", @"\Screenshots\", @"\My Games\"];
    [GeneratedRegex(@"^(edgeupdate|googleupdater|gupdate|microsoftedge(update|elevation)|googlechromeelevation)", RegexOptions.IgnoreCase)]
    private static partial Regex SharedService();

    /// Why this must be kept whatever anyone ticks, or null when it may be deleted.
    public static string? Lock(Item x, TrackedProgram p, bool usedByOthers)
    {
        if (p.Old) return "Recorded by the old Footprint";
        if (x.Before) return "It was already there before";
        if (usedByOthers) return "Other programs use it too";
        if (!OnDisk(x))
        {
            if (x.Kind == ItemKind.Registry && !SafeRegistry(x.Path)) return "Belongs to Windows";
            if (x.Kind is ItemKind.Service or ItemKind.Task && SharedService().IsMatch(x.Path.TrimStart('\\'))) return "Shared between programs";
            return x.Origin is Origin.Setup or Origin.Program ? null : "Not sure it belongs to this program";
        }
        var f = WinPath.Norm(x.Path);
        if (f.Length < 4 || f[1] != ':' || f.Contains(@"\..")) return "Unusual path";
        if (WinPath.IsUnder(f, @"C:\Windows")) return "Inside the Windows folder";
        if (shared.Any(d => WinPath.Has(f, d))) return "Shared between programs";
        if (saves.Any(d => WinPath.Has(f, d)) || WinPath.Ext(f) == ".sav") return "Your saves and settings";
        if (AppPlace(f, p.Folder)) return null;
        var s = f.Split('\\');
        if (s.Length < 3 || !Is(s[1], "Users")) return "Outside the program's own folders";
        return DesktopShortcut(f) && x.Origin == Origin.Setup ? null : "In your own folders";
    }

    /// Only keys clearly made for one program. Whole branches such as HKLM\Software\Microsoft are off limits.
    public static bool SafeRegistry(string key)
    {
        var s = key.Split('\\').ToList();
        if (s.Count < 3 || s[0] is not ("HKLM" or "HKU")) return false;
        s.RemoveRange(0, s[0] == "HKU" ? 2 : 1); // HKU is followed by the user's SID
        if (s.Count < 2 || !Is(s[0], "Software")) return false;
        s.RemoveAt(0);
        if (Is(s[0], "WOW6432Node")) s.RemoveAt(0);
        if (s.Count == 0) return false;
        if (Is(s[0], "Classes"))
        {
            s.RemoveAt(0);
            if (s.Count > 0 && Is(s[0], "WOW6432Node")) s.RemoveAt(0);
            if (s.Count == 0) return false;
            if (Is(s[0], "CLSID", "Interface", "TypeLib", "AppID")) return s.Count > 1;
            // Menus for every file or folder: only one program's own line.
            if (Is(s[0], "*", "Directory", "Folder", "Drive", "AllFilesystemObjects", "Applications", "exefile", "lnkfile")) return s.Count > 2 || (s.Count == 2 && Is(s[0], "Applications"));
            return true;
        }
        if (Is(s[0], "Microsoft", "Policies", "RegisteredApplications", "Clients", "Wow6432Node"))
        {
            var rest = string.Join('\\', s) + "\\";
            return new[] { @"Microsoft\Windows\CurrentVersion\Uninstall\", @"Microsoft\Windows\CurrentVersion\App Paths\" }.Any(ok => rest.StartsWith(ok, Any) && rest.Length > ok.Length);
        }
        return true;
    }

    // ---- network

    /// The PC itself and the home network. A number is how Windows reports an IPv4 address.
    public static bool LocalAddress(object? address)
    {
        var ip = address switch
        {
            IPAddress a => a, int i => new IPAddress(BitConverter.GetBytes(i)), uint u => new IPAddress(BitConverter.GetBytes(u)),
            byte[] { Length: 4 or 16 } b => new IPAddress(b), string t when IPAddress.TryParse(t, out var p) => p, _ => null
        };
        if (ip == null) return false;
        if (ip.IsIPv4MappedToIPv6) ip = ip.MapToIPv4();
        if (IPAddress.IsLoopback(ip)) return true;
        var x = ip.GetAddressBytes();
        if (ip.AddressFamily == AddressFamily.InterNetworkV6) return ip.IsIPv6LinkLocal || ip.IsIPv6UniqueLocal || ip.IsIPv6Multicast;
        return x[0] is 10 or 0 || x[0] >= 224 || (x[0], x[1]) is (192, 168) or (169, 254) || (x[0] == 172 && x[1] is >= 16 and < 32);
    }
}
