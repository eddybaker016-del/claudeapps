using System.Text.Json;

namespace Footprint.Core;

/// Lock: why it can't be deleted. Tick: proven, so chosen without asking.
public sealed record PlanLine(Item Item, string? Lock, bool Tick, string Program);
public sealed record Problem(string Path, string Why);
public sealed record Removal(string? Backup, int Deleted, List<Problem> Failed, List<Problem> Kept, bool StillListed);
public sealed record BackupInfo(string Folder, string Name, DateTime At, int Count, long Bytes, bool Broken);

/// Everything that isn't a file: registry keys, services, startup entries, tasks.
public interface ISystemItems
{
    bool Exists(Item x);
    /// Saves what is needed to put it back, as text. Throws if it can't.
    string Export(Item x);
    void Delete(Item x);
    void Restore(Item x, string saved);
}

/// Complete uninstall: plan, back up, delete, and put back. Only exact things that were recorded are deleted, never a whole folder.
public sealed class Remover(Store store, ISystemItems sys, Disk disk, string root)
{
    /// Saved: the file in the backup, or the text to put back. Null for things that were left where they are.
    sealed record Entry(long Program, Item Item, string? Saved);
    sealed record Backup(List<TrackedProgram> Programs, DateTime At, List<Entry> Things);
    // How the first version wrote its backups.
    sealed record OldEntry(ItemKind Kind, string Path, string AddedBy, DateTime At, string Saved);
    sealed record OldBackup(TrackedProgram Program, DateTime At, List<OldEntry> Entries);

    const string File0 = "backup.json", Unfinished = ".partial";
    const long Spare = 200 << 20;
    string? writing;

    bool Exists(Item x) => Rules.OnDisk(x) ? disk.Exists(x.Path) : sys.Exists(x);

    /// Everything of this program, and of the games, mods and addons inside it, that is still on the PC.
    public List<PlanLine> Plan(long program) => Lines(store.Tree(program)).Select(l => l.Line).ToList();

    List<(long Program, PlanLine Line)> Lines(List<TrackedProgram> tree)
    {
        if (tree.Count == 0) return [];
        var (top, ids) = (tree[0], tree.Select(p => p.Id).ToHashSet());
        var yours = top.Kind != ProgramKind.Program && top.AddedBy == "You"; // you put this mod there, so all of it goes
        var above = store.KeysAboveOthers(ids);
        return tree.SelectMany(p => store.Items(p.Id).Where(Exists).Select(x =>
        {
            var others = store.Owners(x.Path).Any(o => !ids.Contains(o)) || (x.Kind == ItemKind.Registry && above.Contains(x.Path));
            var why = Rules.Lock(x, p, others);
            var near = p == top || (top.Folder != "" && WinPath.IsUnder(p.Folder, top.Folder)); // a game on another drive stays unless you tick it
            return (p.Id, new PlanLine(x, why, why == null && near && (x.Origin == Origin.Setup || (yours && x.Origin == Origin.You)), p.Name));
        })).DistinctBy(l => l.Item2.Item.Path.ToLowerInvariant()).OrderBy(l => l.Item2.Item.Path, StringComparer.OrdinalIgnoreCase).ToList();
    }

    /// Backs up first. If any backup fails, nothing is deleted. Reports steps done and steps in all.
    public Removal Remove(long program, IReadOnlySet<string> paths, Action<int, int>? progress = null)
    {
        var tree = store.Tree(program);
        if (tree.Count == 0) throw new InvalidOperationException("This program is no longer listed");
        // Planned again here, so nothing locked can slip through whatever the page sent.
        var plan = Lines(tree);
        var want = paths.ToHashSet(StringComparer.OrdinalIgnoreCase);
        var chosen = plan.Where(l => want.Remove(l.Line.Item.Path)).ToList();
        if (chosen.FirstOrDefault(l => l.Line.Lock != null).Line is { } no) throw new InvalidOperationException($"Not allowed to delete {no.Item.Path}: {no.Lock}");
        // A thing that went away since the list was shown needs no deleting. Anything else is not ours.
        if (want.FirstOrDefault(w => !tree.Any(p => store.Owners(w).Contains(p.Id))) is { } unknown) throw new InvalidOperationException($"Not allowed to delete {unknown}");

        var failed = chosen.Where(l => Rules.OnDisk(l.Line.Item) && disk.Linked(l.Line.Item.Path)).Select(l => new Problem(l.Line.Item.Path, "Its folder is a link to another place")).ToList();
        chosen.RemoveAll(l => failed.Any(f => f.Path == l.Line.Item.Path));
        string? name = null;
        var deleted = 0;
        if (chosen.Count > 0)
        {
            name = Save(tree, plan, chosen, n => progress?.Invoke(n, chosen.Count * 2));
            var folders = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var gone = new List<string>();
            // Services and startup entries go first, so nothing restarts while files are deleted.
            foreach (var x in chosen.Select(l => l.Line.Item).OrderBy(x => x.Kind == ItemKind.Service ? 0 : Rules.OnDisk(x) ? 2 : 1))
            {
                try
                {
                    if (Rules.OnDisk(x)) { disk.Delete(x.Path); if (WinPath.Parent(x.Path) is { } d) folders.Add(d); }
                    else sys.Delete(x);
                    gone.Add(x.Path);
                    deleted++;
                }
                // Whatever goes wrong with one thing, the rest still goes and the user hears about it.
                catch (Exception e) { failed.Add(new(x.Path, e.Message)); }
                progress?.Invoke(chosen.Count + deleted + failed.Count, chosen.Count * 2);
            }
            store.RemovePaths(gone);
            foreach (var d in folders.OrderByDescending(d => d.Length)) disk.RemoveEmpty(d);
        }
        var left = Lines(tree).Select(l => l.Line).ToList();
        var listed = left.Any(l => l.Tick || (chosen.Count == 0 && l.Lock == null));
        if (!listed)
        {
            // Games in another folder live on without their launcher.
            foreach (var c in store.Children(program).Where(c => !WinPath.IsUnder(c.Folder, tree[0].Folder) && store.Tree(c.Id).Any(q => store.Items(q.Id).Any(Exists)))) { c.ParentId = null; store.Save(c); }
            store.Forget(program);
        }
        store.Log(DateTime.UtcNow, tree[0].Name, deleted > 0 ? $"Removed, {deleted} things deleted, backup kept" : listed ? "Nothing deleted" : "Removed, nothing left to delete");
        return new(name, deleted, failed, left.Where(l => failed.All(f => f.Path != l.Item.Path)).Select(l => new Problem(l.Item.Path, l.Lock ?? "Not ticked")).ToList(), listed);
    }

    string Save(List<TrackedProgram> tree, List<(long Program, PlanLine Line)> plan, List<(long Program, PlanLine Line)> chosen, Action<int> step)
    {
        var need = chosen.Where(l => Rules.OnDisk(l.Line.Item)).Sum(l => disk.Size(l.Line.Item.Path)) + Spare;
        Directory.CreateDirectory(root);
        if (disk.Free(root) is var free && free < need) throw new IOException($"Not enough space for the backup: it needs {need >> 20} MB and the drive has {free >> 20} MB. Free some space, or untick big files.");
        var name = $"{DateTime.UtcNow:yyyyMMdd-HHmmss-fff}-{tree[0].Id}";
        var dir = Path.Combine(root, name + Unfinished);
        writing = name + Unfinished;
        try
        {
            Directory.CreateDirectory(dir);
            var things = new List<Entry>();
            foreach (var (id, l) in chosen)
            {
                var saved = Rules.OnDisk(l.Item) ? $"{things.Count}.bin" : sys.Export(l.Item);
                if (Rules.OnDisk(l.Item)) disk.Copy(l.Item.Path, Path.Combine(dir, saved));
                things.Add(new(id, l.Item, saved));
                step(things.Count);
            }
            things.AddRange(plan.Except(chosen).Select(l => new Entry(l.Program, l.Line.Item, null)));
            File.WriteAllText(Path.Combine(dir, File0), JsonSerializer.Serialize(new Backup(tree, DateTime.UtcNow, things)));
            Directory.Move(dir, Path.Combine(root, name)); // only a finished backup gets its real name
            return name;
        }
        catch { if (Directory.Exists(dir)) Directory.Delete(dir, true); throw; }
        finally { writing = null; }
    }

    static (Backup? New, OldBackup? Old) Read(string dir)
    {
        try
        {
            var text = File.ReadAllText(Path.Combine(dir, File0));
            using var d = JsonDocument.Parse(text);
            return d.RootElement.TryGetProperty("Programs", out _) ? (JsonSerializer.Deserialize<Backup>(text), null) : (null, JsonSerializer.Deserialize<OldBackup>(text));
        }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException) { return (null, null); }
    }

    public List<BackupInfo> Backups() => !Directory.Exists(root) ? [] : new DirectoryInfo(root).GetDirectories().Where(d => d.Name != writing).OrderByDescending(d => d.Name).Select(d =>
    {
        var (n, o) = d.Name.EndsWith(Unfinished) ? default : Read(d.FullName);
        var bytes = d.EnumerateFiles().Sum(f => f.Length);
        return n is { Programs: [var p, ..], Things: { } things } ? new BackupInfo(d.Name, p.Name, n.At, things.Count(e => e.Saved != null), bytes, false)
            : o is { Program: { } q, Entries: { } old } ? new BackupInfo(d.Name, q.Name, o.At, old.Count, bytes, false)
            : new BackupInfo(d.Name, "Unfinished backup", d.CreationTimeUtc, 0, bytes, true);
    }).ToList();

    string Inside(string name) => name is not ("" or "." or "..") && name.IndexOfAny(['/', '\\', ':']) < 0 ? Path.Combine(root, name) : throw new InvalidOperationException("Unusual name");
    public void DeleteBackup(string name) => Directory.Delete(Inside(name), true);

    /// Puts everything back. Files that exist again are left alone. Returns what could not be put back.
    public List<Problem> Restore(string name)
    {
        var dir = Inside(name);
        var (b, old) = Read(dir);
        var bad = new List<Problem>();
        bool Put(Item x, string saved)
        {
            try { if (Rules.OnDisk(x)) disk.Restore(Path.Combine(dir, Path.GetFileName(saved)), x.Path); else sys.Restore(x, saved); return true; }
            catch (Exception e) { bad.Add(new(x.Path, e.Message)); return false; }
        }
        if (old != null) { foreach (var e in old.Entries) Put(new(e.Kind, e.Path, Origin.Unsure, e.AddedBy, e.At), e.Saved); store.Log(DateTime.UtcNow, old.Program.Name, "Put back from backup"); return bad; }
        if (b == null) throw new InvalidOperationException("This backup was never finished, so it can't be put back");
        // Installed again since? Then its things go back to that one.
        var now = new Dictionary<long, long>();
        foreach (var p in b.Programs)
        {
            if (p.ParentId is { } up) p.ParentId = now.GetValueOrDefault(up, up);
            var have = store.Get(p.Id) ?? store.Programs().FirstOrDefault(q => !q.Old && ((p.UninstallKey != "" && WinPath.Same(q.UninstallKey, p.UninstallKey)) || (q.Name == p.Name && WinPath.Same(q.Folder, p.Folder))));
            now[p.Id] = have?.Id ?? p.Id;
            if (have == null) store.Bring(p);
            else if (have.ParentId == null && p.ParentId is { } was && store.Get(was) != null) { have.ParentId = was; store.Save(have); }
        }
        // Files first, so a service finds its program again.
        var back = b.Things.OrderBy(e => Rules.OnDisk(e.Item) ? 0 : 1).Where(e => e.Saved == null ? Exists(e.Item) : Put(e.Item, e.Saved)).ToList();
        foreach (var g in back.GroupBy(e => now.GetValueOrDefault(e.Program, e.Program))) store.Add(g.Key, g.Select(e => e.Item));
        store.Log(DateTime.UtcNow, b.Programs[0].Name, $"Put back from backup, {back.Count(e => e.Saved != null)} things");
        return bad;
    }
}
