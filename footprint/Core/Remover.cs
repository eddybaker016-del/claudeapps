using System.Text.Json;

namespace Footprint.Core;

public sealed record PlanLine(Item Item, string? Keep);

/// Deletes and restores everything that isn't a file. Windows-only parts live in the Tracker.
public interface ISystemItems
{
    bool Exists(Item x);
    /// Saves what is needed to put it back, as text. Throws if it can't.
    string Export(Item x);
    void Delete(Item x);
    void Restore(Item x, string saved);
}

public sealed record BackupEntry(ItemKind Kind, string Path, string AddedBy, DateTime At, string Saved);
public sealed record Backup(TrackedProgram Program, DateTime At, List<BackupEntry> Entries);

/// Complete uninstall: plan, back up, delete, and put back.
/// Only deletes exact things that were recorded, never a folder with unknown files in it.
public sealed class Remover(Store store, ISystemItems sys, string backupRoot)
{
    /// Everything of this program, and of the games, mods and addons inside it, that is still on the PC.
    public List<PlanLine> Plan(long program)
    {
        var all = store.Items(program);
        foreach (var c in Tree(program).Skip(1)) all.AddRange(store.Items(c));
        var ids = Tree(program).ToHashSet();
        return all.DistinctBy(x => x.Path.ToLowerInvariant()).Where(Exists)
            .Select(x => new PlanLine(x, Rules.Protect(x, (store.Owners(x.Path).Any(o => !ids.Contains(o)) || (x.Kind == ItemKind.Registry && store.OthersUnder(x.Path, ids)) ? 2 : 1))))
            .OrderBy(l => l.Item.Path, StringComparer.OrdinalIgnoreCase).ToList();
    }

    IEnumerable<long> Tree(long id) => store.Children(id).SelectMany(c => Tree(c.Id)).Prepend(id);
    static bool OnDisk(Item x) => x.Kind is ItemKind.File or ItemKind.Dll || (x.Kind == ItemKind.Startup && !x.Path.StartsWith("HK"));
    bool Exists(Item x) => OnDisk(x) ? File.Exists(x.Path) : sys.Exists(x);

    /// Backs up first. If any backup fails, nothing is deleted. Returns the backup folder and what could not be deleted.
    public (string Folder, List<(Item Item, string Why)> Failed) Remove(long program, IEnumerable<Item> chosen)
    {
        // Check again here, so nothing protected can slip through whatever the screen sent.
        var allowed = Plan(program).Where(l => l.Keep == null).Select(l => l.Item).ToDictionary(x => x.Path, StringComparer.OrdinalIgnoreCase);
        var items = chosen.Select(x => allowed.GetValueOrDefault(x.Path) ?? throw new InvalidOperationException($"Not allowed to delete {x.Path}")).ToList();
        var p = store.Get(program) ?? throw new ArgumentException("Unknown program");
        var dir = Path.Combine(backupRoot, $"{DateTime.UtcNow:yyyyMMdd-HHmmss-fff}-{program}");
        Directory.CreateDirectory(dir);
        var saved = new List<BackupEntry>();
        try
        {
            foreach (var x in items)
            {
                var text = "";
                if (OnDisk(x)) { text = $"{saved.Count}.bin"; File.Copy(x.Path, Path.Combine(dir, text)); }
                else text = sys.Export(x);
                saved.Add(new(x.Kind, x.Path, x.AddedBy, x.At, text));
            }
            File.WriteAllText(Path.Combine(dir, "backup.json"), JsonSerializer.Serialize(new Backup(p, DateTime.UtcNow, saved)));
        }
        catch { Directory.Delete(dir, true); throw; }

        var failed = new List<(Item, string)>();
        var folders = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        // Services and startup entries go first, so nothing restarts while files are deleted.
        foreach (var x in items.OrderBy(x => x.Kind is ItemKind.Service ? 0 : OnDisk(x) ? 2 : 1))
        {
            try
            {
                if (OnDisk(x))
                {
                    File.SetAttributes(x.Path, FileAttributes.Normal);
                    File.Delete(x.Path);
                    if (Path.GetDirectoryName(x.Path) is { } d) folders.Add(d);
                }
                else sys.Delete(x);
                store.RemovePath(x.Path);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or InvalidOperationException or System.ComponentModel.Win32Exception) { failed.Add((x, e.Message)); }
        }
        foreach (var d in folders.OrderByDescending(d => d.Length)) RemoveEmpty(d);
        if (Plan(program).Count == 0) store.Forget(program);
        store.Log(DateTime.UtcNow, p.Name, $"Removed, {items.Count - failed.Count} things deleted, backup kept");
        return (dir, failed);
    }

    /// Goes up from a folder and removes it only while it is empty. Folders with anything left inside stay.
    static void RemoveEmpty(string? d)
    {
        for (; d != null && Path.GetDirectoryName(d) is { } up && Path.GetDirectoryName(up) != null; d = up)
        {
            try
            {
                if (!Directory.Exists(d)) continue;
                if (new DirectoryInfo(d).Attributes.HasFlag(FileAttributes.ReparsePoint) || Directory.EnumerateFileSystemEntries(d).Any()) return;
                Directory.Delete(d);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return; }
        }
    }

    /// Puts everything back. Files that exist again are left alone. Returns what could not be restored.
    public List<string> Restore(string dir)
    {
        var b = JsonSerializer.Deserialize<Backup>(File.ReadAllText(Path.Combine(dir, "backup.json")))!;
        var bad = new List<string>();
        var back = new List<Item>();
        foreach (var e in b.Entries)
        {
            var x = new Item(e.Kind, e.Path, e.AddedBy, e.At);
            try
            {
                if (OnDisk(x))
                {
                    if (!File.Exists(x.Path)) { Directory.CreateDirectory(Path.GetDirectoryName(x.Path)!); File.Copy(Path.Combine(dir, e.Saved), x.Path); }
                }
                else sys.Restore(x, e.Saved);
                back.Add(x);
            }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or InvalidOperationException or System.ComponentModel.Win32Exception) { bad.Add($"{x.Path}: {ex.Message}"); }
        }
        var p = store.Get(b.Program.Id);
        if (p == null) { p = b.Program; p.Id = 0; if (p.ParentId is { } up && store.Get(up) == null) p.ParentId = null; store.Save(p); }
        store.Add(p.Id, back);
        store.Log(DateTime.UtcNow, p.Name, $"Put back from backup, {back.Count} things");
        return bad;
    }
}
