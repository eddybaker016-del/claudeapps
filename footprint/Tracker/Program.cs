using Footprint.Core;
using Footprint.Windows;

// Command line for the same parts the app uses. The real-install tests run this.
var installers = Environment.GetEnvironmentVariable("FOOTPRINT_INSTALLERS") ?? Data.DefaultInstallers;
using var store = Data.Open();
var remover = Data.Remover(store);
var words = args.Where(a => !a.StartsWith("--")).ToArray();
var rest = string.Join(' ', words.Skip(1));

switch (words.FirstOrDefault())
{
    case "watch":
        Watcher.Verbose = args.Contains("--verbose");
        using (var stop = new CancellationTokenSource())
        {
            var w = new Watcher(store, () => installers, () => installers);
            w.Notice += m => Console.WriteLine($"{DateTime.Now:HH:mm:ss} {m}");
            var saved = WindowsPc.DownloadList(store);
            w.Downloaded += saved.Arrived;
            w.Placed += saved.Placed;
            w.State += p => { if (p != null) Console.WriteLine($"{DateTime.Now:HH:mm:ss} NOT WATCHING: {p}"); };
            Console.CancelKeyPress += (_, e) => { e.Cancel = true; stop.Cancel(); };
            w.Run(stop.Token);
        }
        return 0;
    case "list":
        foreach (var p in store.Programs().Where(p => p.ParentId == null)) Show(p, 0);
        return 0;
    case "show":
        foreach (var x in store.Items(Named(rest).Id)) Console.WriteLine($"{x.Kind,-9} {x.Origin,-8} {x.Path}  [{x.AddedBy}]{(x.Before ? " [was there before]" : "")}");
        return 0;
    case "find":
        foreach (var (p, x) in store.Find(rest)) Console.WriteLine($"{p.Name}: {x.Path}  [{x.Origin}, {x.AddedBy}, {x.At.ToLocalTime():g}]");
        return 0;
    case "history":
        foreach (var h in store.History()) Console.WriteLine($"{h.At.ToLocalTime():g}  {h.Program}: {h.What}");
        return 0;
    case "downloads":
        foreach (var d in WindowsPc.DownloadList(store).All()) Console.WriteLine($"{WinPath.Name(d.Path)}: {string.Join(" | ", d.Places)}  [{d.Url}]");
        return 0;
    case "windows": // what the Windows page shows
        if (words.ElementAtOrDefault(1) is { } part and not "files") { foreach (var r in WindowsParts.List(part)) Console.WriteLine($"{r.Name}  [{r.Tag}]  {r.Id}  {r.Note}"); return 0; }
        var parts = new WindowsParts();
        while (parts.Folder(null).Busy) Thread.Sleep(500);
        foreach (var r in parts.Folder(words.Length > 2 ? string.Join(' ', words.Skip(2)) : null).View.Rows) Console.WriteLine($"{r.Bytes,15} {r.Files,7} {r.Path}");
        return 0;
    case "check": // windows, programs, deep, or file <path>. Only looks.
        var checks = new SecurityCheck(store);
        var what = words.ElementAtOrDefault(1) ?? "windows";
        checks.Start(what, string.Join(' ', words.Skip(2)));
        while (checks.Jobs[what].State == "busy") Thread.Sleep(500);
        var c = checks.Jobs[what];
        foreach (var b in c.Bad) Console.WriteLine($"changed   {b.Path}  ({b.Who})");
        foreach (var b in c.Unknown) Console.WriteLine($"unknown   {b.Path}");
        foreach (var b in c.Unsigned) Console.WriteLine($"unsigned  {b.Path}  ({b.Who})");
        Console.WriteLine($"{c.State}: {c.Good} good of {c.All}, {c.Bad.Count} changed, {c.Unknown.Count} unknown, {c.Unsigned.Count} unsigned {c.Why}");
        return c.State == "done" ? 0 : 2;
    case "uninstall":
    {
        var p = Named(rest);
        if (!args.Contains("--leftovers-only") && !OwnUninstaller.Run(p, CancellationToken.None, args.Contains("--silent"))) { Console.Error.WriteLine("Its uninstaller did not finish, so nothing was deleted."); return 3; }
        Thread.Sleep(2000);
        var plan = remover.Plan(p.Id);
        foreach (var l in plan) Console.WriteLine($"{(l.Tick ? "delete" : "keep  ")} {l.Item.Kind,-9} {l.Item.Path}{(l.Tick ? "" : $"  ({l.Lock ?? l.Item.Origin.ToString()})")}");
        var go = plan.Where(l => l.Tick).Select(l => l.Item.Path).ToHashSet();
        if (!args.Contains("--yes")) { Console.Write($"Back up and delete {go.Count} things? Type yes: "); if (Console.ReadLine() != "yes") return 1; }
        if (store.Get(p.Id) == null) { Console.WriteLine("Nothing was left behind."); return 0; }
        var done = remover.Remove(p.Id, go);
        foreach (var f in done.Failed) Console.WriteLine($"could not delete {f.Path}: {f.Why}");
        Console.WriteLine($"Deleted {done.Deleted}. Backup: {done.Backup}");
        return done.Failed.Count == 0 ? 0 : 2;
    }
    case "backups":
        foreach (var b in remover.Backups()) Console.WriteLine($"{b.Folder}  {b.Name}, {b.Count} things");
        return 0;
    case "restore":
        var bad = remover.Restore(rest);
        foreach (var b in bad) Console.WriteLine($"could not put back {b.Path}: {b.Why}");
        Console.WriteLine("Restored");
        return bad.Count == 0 ? 0 : 2;
    default:
        Console.WriteLine("footprint-cli watch | list | show <program> | find <text> | history | downloads | windows [part] | check <windows|programs|deep|file> | uninstall <program> [--yes] [--leftovers-only] | backups | restore <backup>");
        return 1;
}

void Show(TrackedProgram p, int depth)
{
    Console.WriteLine($"{new string(' ', depth * 2)}{p.Name}  ({p.Kind}, {store.Count(p.Id)} things, by {p.AddedBy}, {p.Folder}){(p.Complete ? "" : " [list may be incomplete]")}{(p.Old ? " [old records]" : "")}");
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
