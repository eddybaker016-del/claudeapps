namespace Footprint.Core;

/// The files of the PC. Tests give a map, so Windows paths can live in a temp folder.
public class Disk(Func<string, string>? map = null)
{
    string At(string path) => map == null ? path : map(path);

    public bool Exists(string path) => File.Exists(At(path));
    public long Size(string path) => new FileInfo(At(path)) is { Exists: true } f ? f.Length : 0;
    /// Free bytes on the drive of a real folder.
    public virtual long Free(string folder) => new DriveInfo(Path.GetPathRoot(Path.GetFullPath(folder))!).AvailableFreeSpace;
    public virtual void Copy(string from, string toReal) => File.Copy(At(from), toReal);
    public virtual void Delete(string path) { File.SetAttributes(At(path), FileAttributes.Normal); File.Delete(At(path)); }
    public void Restore(string fromReal, string path)
    {
        if (File.Exists(At(path))) return;
        Directory.CreateDirectory(At(WinPath.Parent(path)!));
        File.Copy(fromReal, At(path));
    }

    /// True when a folder on the way is only a link to somewhere else, where the file may be someone's.
    public bool Linked(string path)
    {
        for (var d = WinPath.Parent(path); d is { Length: > 3 }; d = WinPath.Parent(d))
            if (Directory.Exists(At(d)) && File.GetAttributes(At(d)).HasFlag(FileAttributes.ReparsePoint)) return true;
        return false;
    }

    /// Goes up from a folder and removes it only while it is empty and belongs to a program.
    public void RemoveEmpty(string? folder)
    {
        for (var d = folder; d != null && !Rules.Generic(d); d = WinPath.Parent(d))
        {
            try
            {
                if (!Directory.Exists(At(d))) continue;
                if (File.GetAttributes(At(d)).HasFlag(FileAttributes.ReparsePoint) || Directory.EnumerateFileSystemEntries(At(d)).Any()) return;
                Directory.Delete(At(d));
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return; }
        }
    }
}
