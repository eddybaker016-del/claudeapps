using System.Runtime.InteropServices;
using System.Text;
using Footprint.Core;
using Microsoft.Win32;

namespace Footprint.Windows;

public sealed record PersonFile(string Id, string? Group, string Name, string Folder, long Bytes, DateTime At, bool Fits);

/// Big files and duplicates among the person's own files. Only what the last look found can be deleted.
public sealed class PersonFiles
{
    readonly Lock gate = new();
    readonly Dictionary<string, (Found File, int? Group)> found = new(StringComparer.OrdinalIgnoreCase);
    List<List<string>> groups = [];
    CancellationTokenSource? going;

    public List<PersonFile> Big()
    {
        var l = Own(Stop()).Where(f => f.Bytes >= OwnFiles.Big).OrderByDescending(f => f.Bytes).Take(200).ToList();
        lock (gate) { found.Clear(); groups = []; foreach (var f in l) found[f.Path] = (f, null); }
        return [.. l.Select(f => Show(f, null))];
    }

    public List<PersonFile> Twice()
    {
        var stop = Stop();
        var l = Duplicates.Find(Own(stop).Where(f => f.Bytes >= OwnFiles.Twin), OnDisk, stop).Take(300).ToList();
        lock (gate)
        {
            found.Clear();
            groups = [.. l.Select(g => g.Select(f => f.Path).ToList())];
            foreach (var (i, g) in l.Index()) foreach (var f in g) found[f.Path] = (f, i);
        }
        return [.. l.Index().SelectMany(g => g.Item.Select(f => Show(f, g.Index.ToString())))];
    }

    /// A new look ends the one before it.
    CancellationToken Stop() { lock (gate) { going?.Cancel(); return (going = new()).Token; } }

    static PersonFile Show(Found f, string? group) => new(f.Path, group, WinPath.Name(f.Path), WinPath.Parent(f.Path) ?? "", f.Bytes, f.At, Fits(f));

    // ---- looking

    static IEnumerable<Found> Own(CancellationToken stop)
    {
        var apps = AppList.Folders();
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        string[] known = [.. new[] { Environment.SpecialFolder.Desktop, Environment.SpecialFolder.MyDocuments, Environment.SpecialFolder.MyPictures, Environment.SpecialFolder.MyVideos, Environment.SpecialFolder.MyMusic }.Select(Environment.GetFolderPath), Path.Combine(home, "Downloads"), home, .. DriveInfo.GetDrives().Where(d => d is { DriveType: DriveType.Fixed, IsReady: true }).Select(d => d.Name)];
        // These hold all kinds of things, so a setup file lying next to a DLL doesn't make them a program.
        var mixed = known.Where(k => k != "").Select(WinPath.Norm).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var todo = new Stack<string>(mixed);
        while (todo.TryPop(out var dir))
        {
            stop.ThrowIfCancellationRequested();
            if (!seen.Add(WinPath.Norm(dir))) continue;
            var (files, below) = (new List<FileInfo>(), new List<string>());
            try
            {
                foreach (var e in new DirectoryInfo(dir).EnumerateFileSystemInfos("*", new System.IO.EnumerationOptions { IgnoreInaccessible = true, AttributesToSkip = FileAttributes.System }))
                    if (e is FileInfo f) files.Add(f);
                    else if (e.LinkTarget == null && !OwnFiles.Skip(e.FullName, apps)) below.Add(e.FullName); // OneDrive's folders are links of another kind, and those count
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { continue; }
            if (!mixed.Contains(WinPath.Norm(dir)) && OwnFiles.IsProgram(files.Select(f => f.Name))) continue;
            foreach (var b in below) todo.Push(b);
            foreach (var f in files) if (Files.Safe(() => OwnFiles.Counts(f.Name, f.Attributes), false)) yield return new(f.FullName, f.Length, f.LastWriteTimeUtc);
        }
    }

    // ---- deleting

    static bool Same(Found f) => Files.Safe(() => new FileInfo(f.Path) is { Exists: true } i && i.Length == f.Bytes && i.LastWriteTimeUtc == f.At, false);

    /// gone: the files the person was told are too big for the Recycle Bin.
    public void Delete(IReadOnlyCollection<string> ids, IReadOnlyCollection<string> gone)
    {
        List<Found> l;
        lock (gate)
        {
            l = [.. ids.Select(i => found.TryGetValue(i, out var f) ? f.File : throw new InvalidOperationException("Look for files again first"))];
            if (l.FirstOrDefault(f => !Same(f)) is { } changed) throw new InvalidOperationException($"{WinPath.Name(changed.Path)} changed or moved since you opened this page, so nothing was deleted. Open the page again.");
            if (groups.Any(g => g.Any(ids.Contains) && !Duplicates.LeavesOne(g, ids, p => Same(found[p].File)))) throw new InvalidOperationException("The copy that stays is gone or changed, so nothing was deleted. Open the page again.");
            if (l.FirstOrDefault(f => !Fits(f) && !gone.Contains(f.Path)) is { } big) throw new InvalidOperationException($"{WinPath.Name(big.Path)} no longer fits in the Recycle Bin, so nothing was deleted. Open the page again.");
        }
        foreach (var f in l)
        {
            // 0x0614: no questions and no error windows. 0x40: to the Recycle Bin. 0x4000: ask after all if Windows would delete it for good.
            var op = new Operation { What = 3, From = f.Path + "\0\0", Flags = (ushort)(gone.Contains(f.Path) ? 0x0614 : 0x4654) };
            var code = SHFileOperation(ref op);
            if (code != 0 || op.Stopped || File.Exists(f.Path)) throw new InvalidOperationException($"{WinPath.Name(f.Path)} could not be deleted. It may be open in an app.");
            lock (gate) found.Remove(f.Path);
        }
    }

    public string Known(string id) { lock (gate) return found.ContainsKey(id) ? id : throw new InvalidOperationException("Look for files again first"); }

    // ---- the Recycle Bin's size

    static bool Fits(Found f)
    {
        var root = Path.GetPathRoot(f.Path)!;
        var volume = new StringBuilder(60);
        if (!GetVolumeName(root, volume, volume.Capacity)) return false;
        var id = volume.ToString()[@"\\?\Volume".Length..].TrimEnd('\\');
        using var k = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Explorer\BitBucket\Volume\" + id);
        if (k?.GetValue("NukeOnDelete") is 1) return false;
        // Without a setting yet, Windows takes about 5 percent of a big drive.
        return f.Bytes < (k?.GetValue("MaxCapacity") is int mb ? (long)(uint)mb << 20 : new DriveInfo(root).TotalSize / 20);
    }

    /// One file can have two names on a drive. Deleting one of those frees nothing.
    static string? OnDisk(string path)
    {
        try { using var h = File.OpenHandle(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete); return GetFileInformationByHandle(h, out var i) ? $"{i.Volume}-{i.IndexHigh}-{i.IndexLow}" : null; }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return null; }
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)] struct Operation { public nint Owner; public uint What; public string From; public string? To; public ushort Flags; [MarshalAs(UnmanagedType.Bool)] public bool Stopped; public nint Names; public string? Title; }
    [DllImport("shell32.dll", CharSet = CharSet.Unicode, EntryPoint = "SHFileOperationW")] static extern int SHFileOperation(ref Operation op);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, EntryPoint = "GetVolumeNameForVolumeMountPointW")] static extern bool GetVolumeName(string root, StringBuilder name, int size);
    [StructLayout(LayoutKind.Sequential)] struct Info { public uint Attributes, C1, C2, A1, A2, W1, W2, Volume, SizeHigh, SizeLow, Links, IndexHigh, IndexLow; }
    [DllImport("kernel32.dll")] static extern bool GetFileInformationByHandle(Microsoft.Win32.SafeHandles.SafeFileHandle h, out Info i);
}
