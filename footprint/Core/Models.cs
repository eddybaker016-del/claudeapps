namespace Footprint.Core;

public enum ItemKind { File, Dll, Registry, Service, Startup, Task }
public enum ProgramKind { Program, Game, Mod, Addon }

/// One thing a program added. Replaced = it was already there before, so it is never deleted by us.
public sealed record Item(ItemKind Kind, string Path, string AddedBy, DateTime At, bool Replaced = false);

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
    /// False when Windows dropped some events during the install, so the list may have holes.
    public bool Complete { get; set; } = true;
}

/// What an installer wrote under the Windows "Uninstall" registry key.
public sealed record UninstallEntry(string Key, string Name, string Folder, string Command);

/// What the engine needs to ask Windows. Faked in tests.
public interface ISystemProbe
{
    bool FileExists(string path);
    DateTime? CreatedUtc(string path);
    /// Text of a small file, or null.
    string? ReadText(string path);
    /// Registry keys, services, startup entries and tasks that are new since the last call to Rebase.
    IReadOnlyList<(ItemKind Kind, string Path)> NewSince();
    void Rebase();
    IReadOnlyList<UninstallEntry> UninstallEntries();
    /// Friendly name stored inside an exe, or null.
    string? ProductName(string exe);
    /// Copies the setup file (for msiexec, the .msi it was given) to the installers folder and returns where, or null.
    string? KeepInstaller(string exe, int pid);
}
