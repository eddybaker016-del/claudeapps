namespace Footprint.Core;

public enum ItemKind { File, Dll, Registry, Service, Startup, Task }
public enum ProgramKind { Program, Game, Mod, Addon }

/// How we know who a thing belongs to. Only Setup is proof enough to tick something for deletion.
public enum Origin
{
    /// Its own setup made it, or its launcher did (Steam, CurseForge).
    Setup,
    /// The program made it while being used.
    Program,
    /// Copied in by hand.
    You,
    /// Another program made it.
    Other,
    /// Can't tell which install made it, or the old version of Footprint recorded it.
    Unsure
}

/// One thing on the PC that belongs to a program. Before = it was already there, so it is never deleted.
public sealed record Item(ItemKind Kind, string Path, Origin Origin, string AddedBy, DateTime At, bool Before = false);

public sealed class TrackedProgram
{
    public long Id { get; set; }
    public long? ParentId { get; set; }
    public ProgramKind Kind { get; set; }
    public string Name { get; set; } = "";
    public string Folder { get; set; } = "";
    public string AddedBy { get; set; } = "";
    public DateTime InstalledAt { get; set; }
    public string Installer { get; set; } = "";
    public string UninstallKey { get; set; } = "";
    public string UninstallCommand { get; set; } = "";
    /// False when something was missed during the install, so the list may have holes.
    public bool Complete { get; set; } = true;
    /// Recorded by the first version of Footprint, which could mix programs up. Only for viewing.
    public bool Old { get; set; }
}

/// What an installer wrote under the Windows "Uninstall" registry key.
public sealed record UninstallEntry(string Key, string Name, string Folder, string Command, string Icon = "");

/// A new registry key, service, startup entry or task. Text holds what it says inside: commands, folders, values.
/// At is when it was made, if Windows knows.
public sealed record Thing(ItemKind Kind, string Path, string Text = "", DateTime? At = null);

/// What the engine asks the PC. Faked in tests.
public interface IPc
{
    bool FileExists(string path);
    /// False also when the drive is unplugged, so a missing drive is never taken for deleted files.
    bool DriveReady(string path);
    bool FolderExists(string path);
    IEnumerable<string> FilesUnder(string folder);
    DateTime? CreatedUtc(string path);
    /// Text of a small file, or null.
    string? ReadText(string path);
    IEnumerable<string> SteamManifests(string steamapps);
    /// Whether a recorded thing that isn't a file is still there.
    bool Exists(Item x);
    /// Everything new since the last call to Rebase.
    IReadOnlyList<Thing> NewSince();
    void Rebase();
    IReadOnlyList<UninstallEntry> UninstallEntries();
    /// Friendly name stored inside an exe, or null.
    string? ProductName(string exe);
    /// Copies the setup file (for msiexec, the .msi it was given) to the installers folder and returns where, or null.
    string? KeepInstaller(string exe, int pid);
    bool InDownloads(string path);
}
