using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using Footprint.Core;
using Microsoft.Win32.SafeHandles;

namespace Footprint.Windows;

/// Looking through folders, and deleting without ever leaving the folder that is being cleaned.
public static class Files
{
    static readonly System.IO.EnumerationOptions deep = new() { RecurseSubdirectories = true, IgnoreInaccessible = true, AttributesToSkip = FileAttributes.ReparsePoint };
    public static readonly System.IO.EnumerationOptions Flat = new() { IgnoreInaccessible = true, AttributesToSkip = FileAttributes.ReparsePoint };

    public static T Safe<T>(Func<T> f, T none) { try { return f(); } catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return none; } }

    /// Links to other folders are not followed.
    public static IEnumerable<FileInfo> Under(string dir) => Directory.Exists(dir) ? new DirectoryInfo(dir).EnumerateFiles("*", deep) : [];
    public static long Size(string path) => File.Exists(path) ? Safe(() => new FileInfo(path).Length, 0) : Under(path).Sum(f => Safe(() => f.Length, 0));

    /// Deletes these files and folders. root: nothing outside of it is deleted, also when somebody swaps a folder for a link meanwhile. Things in use stay.
    public static void Delete(IEnumerable<string> paths, string root)
    {
        var real = Real(root);
        if (real == null) return;
        foreach (var p in paths)
        {
            using var h = Open(p, 0x10080); // DELETE and read attributes
            if (h.IsInvalid || Name(h) is not { } n || !WinPath.IsUnder(n, real)) continue;
            var how = 0x13; // delete now, also when it is marked read-only
            if (!SetFileInformationByHandle(h, 21, ref how, 4)) { how = 1; SetFileInformationByHandle(h, 4, ref how, 4); }
        }
    }

    /// Empties a folder, and takes the folder itself too when asked.
    public static void Wipe(string dir, bool itself = false)
    {
        if (!Directory.Exists(dir) || Safe(() => File.GetAttributes(dir), FileAttributes.ReparsePoint).HasFlag(FileAttributes.ReparsePoint)) return;
        Delete(Under(dir).Select(f => f.FullName).ToList(), dir);
        // Links inside are deleted as links. What they point to stays.
        var links = new List<string>();
        void Find(string d) { foreach (var e in Safe(() => new DirectoryInfo(d).GetFileSystemInfos("*", new System.IO.EnumerationOptions { IgnoreInaccessible = true, AttributesToSkip = 0 }), [])) if (e.Attributes.HasFlag(FileAttributes.ReparsePoint)) links.Add(e.FullName); else if (e is DirectoryInfo) Find(e.FullName); }
        if (itself) { Find(dir); Delete(links, dir); }
        Delete(Folders(dir), dir);
        if (itself) Delete([dir], Path.GetPathRoot(dir)!);
    }
    /// The deepest first, so a folder is empty by its turn. One that isn't stays.
    public static List<string> Folders(string dir) => Directory.Exists(dir) ? [.. Directory.EnumerateDirectories(dir, "*", deep).OrderByDescending(x => x.Length)] : [];

    static SafeFileHandle Open(string p, uint access) => CreateFile(@"\\?\" + p, access, 7, 0, 3, 0x02200000, 0); // the link itself, not what it points to
    static string? Real(string dir) { using var h = CreateFile(@"\\?\" + dir, 0x80, 7, 0, 3, 0x02000000, 0); return h.IsInvalid ? null : Name(h); }
    static string? Name(SafeFileHandle h)
    {
        var b = new StringBuilder(33000);
        return GetFinalPathNameByHandle(h, b, b.Capacity, 0) is > 0 and < 33000 ? WinPath.Norm(b.ToString()) : null;
    }

    /// Lets an administrator delete what only Windows itself owns, for the leftovers of an old Windows.
    public static void AsBackupTool(Action f)
    {
        string[] names = ["SeBackupPrivilege", "SeRestorePrivilege"];
        if (!OpenProcessToken(Process.GetCurrentProcess().Handle, 0x28, out var token)) throw new UnauthorizedAccessException("Windows did not allow it");
        using (token)
            try { foreach (var n in names) Turn(token, n, 2); f(); } finally { foreach (var n in names) Turn(token, n, 0); }
        static void Turn(SafeFileHandle t, string n, int on)
        {
            var p = new Privilege { Count = 1, Attributes = on };
            if (LookupPrivilegeValue(null, n, out p.Id)) AdjustTokenPrivileges(t, false, ref p, 0, 0, 0);
        }
    }

    [StructLayout(LayoutKind.Sequential, Pack = 4)] struct Privilege { public int Count; public long Id; public int Attributes; }
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, EntryPoint = "CreateFileW", SetLastError = true)] static extern SafeFileHandle CreateFile(string name, uint access, int share, nint security, int how, uint flags, nint like);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, EntryPoint = "GetFinalPathNameByHandleW")] static extern int GetFinalPathNameByHandle(SafeFileHandle h, StringBuilder name, int size, int flags);
    [DllImport("kernel32.dll")] static extern bool SetFileInformationByHandle(SafeFileHandle h, int what, ref int value, int size);
    [DllImport("advapi32.dll")] static extern bool OpenProcessToken(nint process, int access, out SafeFileHandle token);
    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, EntryPoint = "LookupPrivilegeValueW")] static extern bool LookupPrivilegeValue(string? pc, string name, out long id);
    [DllImport("advapi32.dll")] static extern bool AdjustTokenPrivileges(SafeFileHandle token, bool none, ref Privilege p, int size, nint old, nint oldSize);
}
