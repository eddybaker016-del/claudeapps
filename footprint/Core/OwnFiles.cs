namespace Footprint.Core;

public sealed record Found(string Path, long Bytes, DateTime At);

/// Which folders and files are the person's own. Big files and Duplicates only ever look there.
public static class OwnFiles
{
    public const long Big = 500L << 20, Twin = 256 << 10;

    /// Folders of Windows, of apps, games and launchers, of backups, and of saves.
    static readonly HashSet<string> names = new(StringComparer.OrdinalIgnoreCase)
    {
        "Windows", "Windows.old", "Program Files", "Program Files (x86)", "ProgramData", "Users", "Recovery", "PerfLogs", "MSOCache", "Config.Msi", "System Volume Information", "Documents and Settings", "ESD", "OneDriveTemp", "inetpub",
        "AppData", "Application Data", "Local Settings", "WindowsApps", "WpSystem", "WUDownloadCache", "DeliveryOptimization", "XboxGames", "ModifiableWindowsApps",
        "SteamLibrary", "Steam", "steamapps", "SteamApps", "Epic Games", "GOG Games", "GOG Galaxy", "Battle.net", "World of Warcraft", "Riot Games", "Ubisoft", "Ubisoft Game Launcher", "EA Games", "Origin Games", "Rockstar Games", "Games", "Jeux", "CurseForge", "Minecraft", "itch", "Amazon Games",
        "My Games", "Mes jeux", "Saved Games", "Savegames", "Saves", "FileHistory", "WindowsImageBackup", "node_modules", "site-packages", "Intel", "AMD", "NVIDIA", "Drivers"
    };

    /// apps: the folders of installed apps.
    public static bool Skip(string folder, IEnumerable<string> apps)
    {
        var n = WinPath.Name(folder);
        return n.StartsWith('$') || n.StartsWith('.') || names.Contains(n) || apps.Any(a => WinPath.Same(folder, a) || WinPath.IsUnder(folder, a));
    }

    /// A program with the parts it needs next to it. One setup file alone is not a program.
    public static bool IsProgram(IEnumerable<string> files)
    {
        var (exe, part) = (false, false);
        foreach (var f in files) { var x = WinPath.Ext(f); exe |= x == ".exe"; part |= x is ".dll" or ".pak"; }
        return exe && part;
    }

    /// 0x400000 and 0x40000: the file is only online, and reading it would download it.
    public static bool Counts(string name, FileAttributes a) =>
        (a & (FileAttributes.System | FileAttributes.Offline | FileAttributes.ReparsePoint | FileAttributes.Temporary | (FileAttributes)0x440000)) == 0
        && WinPath.Ext(name) is not (".sys" or ".dll" or ".ini" or ".lnk" or ".tmp" or ".part" or ".crdownload" or ".partial" or ".download" or ".opdownload" or ".ost" or ".db" or ".sqlite" or ".sav" or ".save");
}
