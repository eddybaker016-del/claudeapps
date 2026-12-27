using System.Buffers.Binary;
using System.Text.RegularExpressions;

namespace Footprint.Core;

/// When a program was last opened, from three notes Windows keeps by itself.
public static class LastUse
{
    static readonly Dictionary<string, string> known = new(StringComparer.OrdinalIgnoreCase)
    {
        ["{6D809377-6AF0-444B-8957-A3773F02200E}"] = @"C:\Program Files", ["{7C5A40EF-A0FB-4BFC-874A-C0F2E0B9FA8E}"] = @"C:\Program Files (x86)", ["{1AC14E77-02E7-4E5D-B744-2EB1AE5198B7}"] = @"C:\Windows\System32"
    };

    /// Explorer's notes: names in ROT13, the time at byte 60.
    public static (string Path, DateTime At)? UserAssist(string name, byte[] data)
    {
        if (data.Length < 68) return null;
        var p = string.Concat(name.Select(c => c is >= 'a' and <= 'z' ? (char)('a' + (c - 'a' + 13) % 26) : c is >= 'A' and <= 'Z' ? (char)('A' + (c - 'A' + 13) % 26) : c));
        if (!p.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) return null;
        if (p.StartsWith('{') && p.IndexOf('}') is var i and > 0) { if (!known.TryGetValue(p[..(i + 1)], out var root)) return null; p = root + p[(i + 1)..]; }
        var t = BinaryPrimitives.ReadInt64LittleEndian(data.AsSpan(60));
        return t <= 0 ? null : (p, DateTime.FromFileTimeUtc(t));
    }

    /// Windows' notes for starting programs faster: VLC.EXE-1A2B3C4D.pf
    public static string? Prefetch(string file) => Regex.Match(file, @"^(.+\.exe)-[0-9A-F]{6,8}\.pf$", RegexOptions.IgnoreCase) is { Success: true } m ? m.Groups[1].Value.ToLowerInvariant() : null;
}

public static class AppRules
{
    /// The program and its words in an uninstall command.
    public static (string Exe, string Args) Command(string c)
    {
        c = c.Trim();
        var i = c.StartsWith('"') ? c.IndexOf('"', 1) : c.IndexOf(".exe", StringComparison.OrdinalIgnoreCase) is var e and >= 0 ? e + 4 : c.Length;
        var (exe, args) = c.StartsWith('"') && i > 0 ? (c[1..i], c[(i + 1)..].Trim()) : (c[..i], c[i..].Trim());
        if (WinPath.Name(exe).Equals("msiexec.exe", StringComparison.OrdinalIgnoreCase)) args = Regex.Replace(args, "/I", "/X", RegexOptions.IgnoreCase);
        return (exe, args);
    }

    public static string? Steam(string command) => Regex.Match(command, @"steam://uninstall/\d+") is { Success: true } m ? m.Value : null;

    /// False for folders that many apps share.
    public static bool OwnFolder(string folder)
    {
        folder = WinPath.Norm(folder.Trim('"', ' '));
        if (folder.Length < 4 || folder[1] != ':') return false;
        if (WinPath.IsUnder(folder, @"C:\Windows") || WinPath.Same(folder, @"C:\Windows")) return false;
        var parts = folder.Split('\\');
        if (parts.Length == 2) return parts[1].ToLowerInvariant() is not ("program files" or "program files (x86)" or "programdata" or "users" or "games");
        if (parts[1].Equals("Users", StringComparison.OrdinalIgnoreCase)) return parts.Length > 4 && !(parts[3].Equals("AppData", StringComparison.OrdinalIgnoreCase) && (parts.Length == 5 || parts.Length == 6 && parts[5].Equals("Programs", StringComparison.OrdinalIgnoreCase)));
        return !folder.EndsWith(@"\Common Files", StringComparison.OrdinalIgnoreCase);
    }
}

public sealed record Software(string Name, string What, string Site, string Starts = "");

/// Official websites. Footprint only opens them, in the normal browser.
public static class Sites
{
    public static readonly Software[] Get =
    [
        new("Google Chrome", "Web browser", "https://www.google.com/chrome/"), new("Mozilla Firefox", "Web browser", "https://www.firefox.com/"), new("Brave", "Web browser", "https://brave.com/download/"),
        new("Steam", "Games", "https://store.steampowered.com/about/"), new("Battle.net", "Games", "https://download.battle.net/"), new("Epic Games Launcher", "Games", "https://store.epicgames.com/download"), new("CurseForge", "Mods and addons", "https://www.curseforge.com/download/app"),
        new("Discord", "Chat", "https://discord.com/download"), new("VLC media player", "Videos and music", "https://www.videolan.org/vlc/"), new("Spotify", "Music", "https://www.spotify.com/download/"), new("OBS Studio", "Recording and streaming", "https://obsproject.com/download"),
        new("7-Zip", "Zip files", "https://www.7-zip.org/"), new("Notepad++", "Text editor", "https://notepad-plus-plus.org/downloads/"), new("LibreOffice", "Documents", "https://www.libreoffice.org/download/")
    ];

    /// The website for an installed app: a known one first, else the one its maker wrote in Windows' list of apps.
    public static string? Of(string name, string own) => Get.FirstOrDefault(s => Is(name, s))?.Site ?? Safe(own);
    public static bool Is(string installed, Software s) => installed.Equals(s.Name, StringComparison.OrdinalIgnoreCase) || installed.StartsWith(s.Name + " ", StringComparison.OrdinalIgnoreCase);
    public static string? Safe(string? url) => Uri.TryCreate(url, UriKind.Absolute, out var u) && u is { Scheme: "https", UserInfo: "", IsDefaultPort: true } && u.Host.Contains('.') ? u.AbsoluteUri : null;

    /// Where the makers of graphics cards keep their drivers.
    public static string? Maker(string name) => name switch { "NVIDIA" => "https://www.nvidia.com/en-us/drivers/", "AMD" => "https://www.amd.com/en/support/download/drivers.html", "Intel" => "https://www.intel.com/content/www/us/en/download-center/home.html", _ => null };
}
