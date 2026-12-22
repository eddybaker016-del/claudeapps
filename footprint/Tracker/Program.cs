using System.Diagnostics;
using System.Security.AccessControl;
using System.Security.Principal;
using Footprint.Core;
using Footprint.Tracker;

// Command line for the tracking engine. The app's screens will use the same parts.
var data = Environment.GetEnvironmentVariable("FOOTPRINT_DATA") ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), "Footprint");
var installers = Environment.GetEnvironmentVariable("FOOTPRINT_INSTALLERS") ?? (Directory.Exists(@"D:\") && new DriveInfo("D").DriveType == DriveType.Fixed ? @"D:\Installers" : @"C:\Installers");
SafeFolder(data);
using var store = new Store(Path.Combine(data, "footprint.db"));
var remover = new Remover(store, new WindowsItems(), Path.Combine(data, "Backups"));
var words = args.Where(a => !a.StartsWith("--")).ToArray();
var rest = string.Join(' ', words.Skip(1));

switch (words.FirstOrDefault())
{
    case "watch":
        Watcher.Verbose = args.Contains("--verbose");
        using (var stop = new CancellationTokenSource())
        using (var w = new Watcher(store, installers))
        {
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
        if (!args.Contains("--leftovers-only") && p.UninstallCommand != "") RunOwnUninstaller(p);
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

void RunOwnUninstaller(TrackedProgram p)
{
    var (exe, a) = Rules.SplitCommand(Environment.ExpandEnvironmentVariables(p.UninstallCommand), File.Exists);
    var key = new Item(ItemKind.Registry, p.UninstallKey, "", DateTime.UtcNow);
    var sys = new WindowsItems();
    if (!sys.Exists(key)) return; // already uninstalled
    if (args.Contains("--silent")) a += WinPath.Name(exe).StartsWith("msiexec", StringComparison.OrdinalIgnoreCase) ? " /qn" : " /S";
    Console.WriteLine($"Running its own uninstaller: {exe} {a}");
    using (var u = Process.Start(new ProcessStartInfo(exe, a) { UseShellExecute = true })) u?.WaitForExit();
    // Many uninstallers hand over to a copy of themselves and exit at once.
    for (var i = 0; i < 60 && sys.Exists(key); i++) Thread.Sleep(1000);
    if (sys.Exists(key)) { Console.Error.WriteLine("Its uninstaller did not finish, so nothing was deleted."); Environment.Exit(3); }
    Thread.Sleep(3000);
}

// Only administrators may change this folder: a planted backup could otherwise put files anywhere.
static void SafeFolder(string dir)
{
    var s = new DirectorySecurity();
    s.SetAccessRuleProtection(true, false);
    const InheritanceFlags all = InheritanceFlags.ContainerInherit | InheritanceFlags.ObjectInherit;
    foreach (var (who, what) in new[] { (WellKnownSidType.BuiltinAdministratorsSid, FileSystemRights.FullControl), (WellKnownSidType.LocalSystemSid, FileSystemRights.FullControl), (WellKnownSidType.BuiltinUsersSid, FileSystemRights.ReadAndExecute) })
        s.AddAccessRule(new(new SecurityIdentifier(who, null), what, all, PropagationFlags.None, AccessControlType.Allow));
    s.SetOwner(new SecurityIdentifier(WellKnownSidType.BuiltinAdministratorsSid, null));
    var d = new DirectoryInfo(dir);
    if (d.Exists) d.SetAccessControl(s); else s.CreateDirectory(dir);
}
