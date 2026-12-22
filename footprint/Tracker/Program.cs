using Footprint.Core;
using Footprint.Windows;

// Command line for the tracking engine. The app's screens will use the same parts.
var data = Environment.GetEnvironmentVariable("FOOTPRINT_DATA") ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Footprint");
var installers = Environment.GetEnvironmentVariable("FOOTPRINT_INSTALLERS") ?? (Directory.Exists(@"D:\") && new DriveInfo("D").DriveType == DriveType.Fixed ? @"D:\Installers" : @"C:\Installers");
SafeFolder.Make(data);
using var store = new Store(Path.Combine(data, "footprint.db"));
var remover = new Remover(store, new WindowsItems(), Path.Combine(data, "Backups"));
var words = args.Where(a => !a.StartsWith("--")).ToArray();
var rest = string.Join(' ', words.Skip(1));

switch (words.FirstOrDefault())
{
    case "watch":
        Watcher.Verbose = args.Contains("--verbose");
        using (var stop = new CancellationTokenSource())
        using (var w = new Watcher(store, () => installers))
        {
            w.Notice += m => Console.WriteLine($"{DateTime.Now:HH:mm:ss} {m}");
            Console.CancelKeyPress += (_, e) => { e.Cancel = true; stop.Cancel(); };
            w.Run(stop.Token);
        }
        return 0;
    case "list":
        foreach (var p in store.Programs().Where(p => p.ParentId == null)) Show(p, 0);
        return 0;
    case "show":
        foreach (var x in store.Items(Named(rest).Id)) Console.WriteLine($"{x.Kind,-9} {x.Path}  [{x.AddedBy}]{(x.Replaced ? " [was there before]" : "")}");
        return 0;
    case "find":
        foreach (var (p, x) in store.Find(rest)) Console.WriteLine($"{p.Name}: {x.Path}  [{x.AddedBy}, {x.At.ToLocalTime():g}]");
        return 0;
    case "history":
        foreach (var h in store.History()) Console.WriteLine($"{h.At.ToLocalTime():g}  {h.Program}: {h.What}");
        return 0;
    case "uninstall":
    {
        var p = Named(rest);
        if (!args.Contains("--leftovers-only") && !OwnUninstaller.Run(p, args.Contains("--silent"))) { Console.Error.WriteLine("Its uninstaller did not finish, so nothing was deleted."); return 3; }
        var plan = remover.Plan(p.Id);
        string? Keep(PlanLine l) => l.Keep ?? (l.Item.AddedBy == "You" ? "Added by you" : null);
        foreach (var l in plan) Console.WriteLine($"{(Keep(l) == null ? "delete" : "keep  ")} {l.Item.Kind,-9} {l.Item.Path}{(Keep(l) is { } why ? $"  ({why})" : "")}");
        var go = plan.Where(l => Keep(l) == null).Select(l => l.Item).ToList();
        if (!args.Contains("--yes")) { Console.Write($"Back up and delete {go.Count} things? Type yes: "); if (Console.ReadLine() != "yes") return 1; }
        var (dir, failed) = remover.Remove(p.Id, go);
        foreach (var f in failed) Console.WriteLine($"could not delete {f.Item.Path}: {f.Why}");
        Console.WriteLine($"Deleted {go.Count - failed.Count}. Backup: {dir}");
        return failed.Count == 0 ? 0 : 2;
    }
    case "restore":
        var bad = remover.Restore(Path.Combine(data, "Backups", Path.GetFileName(rest)));
        foreach (var b in bad) Console.WriteLine("could not restore " + b);
        Console.WriteLine("Restored");
        return bad.Count == 0 ? 0 : 2;
    default:
        Console.WriteLine("footprint watch | list | show <program> | find <text> | history | uninstall <program> [--yes] [--leftovers-only] | restore <backup>");
        return 1;
}

void Show(TrackedProgram p, int depth)
{
    Console.WriteLine($"{new string(' ', depth * 2)}{p.Name}  ({p.Kind}, {store.Items(p.Id).Count} things, by {p.AddedBy}){(p.Complete ? "" : " [list may be incomplete]")}");
    foreach (var c in store.Children(p.Id)) Show(c, depth + 1);
}

TrackedProgram Named(string name)
{
    var all = store.Programs();
    var hit = all.Where(p => p.Name.Equals(name, StringComparison.OrdinalIgnoreCase)).ToList();
    if (hit.Count == 0) hit = all.Where(p => p.Name.Contains(name, StringComparison.OrdinalIgnoreCase)).ToList();
    if (hit.Count == 1) return hit[0];
    Console.Error.WriteLine(hit.Count == 0 ? $"No program called {name}" : "Which one? " + string.Join(", ", hit.Select(h => h.Name)));
    Environment.Exit(1);
    return null!;
}
