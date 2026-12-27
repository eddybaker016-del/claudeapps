using System.Text.Json;
using Footprint.Core;
using Footprint.Windows;

// Command line for the same parts the app uses. The tests on a real Windows run this. Answers are JSON.
var state = Data.Open();
var files = new PersonFiles();
var rest = args.Skip(1).ToList();
void Show(object? o) => Console.WriteLine(JsonSerializer.Serialize(o, new JsonSerializerOptions(JsonSerializerDefaults.Web) { WriteIndented = true }));

switch (args.FirstOrDefault())
{
    case "scan": Show(Cleaner.Scan(state)); return 0;
    case "clean": var (freed, skipped) = Cleaner.Clean(state, rest, (n, all, name) => Console.Error.WriteLine($"{n} of {all} {name}")); Show(new { freed, skipped }); return 0;
    case "measure": Drives.Measure(state); Show(Drives.All(state.Read(), Cleaner.OnC(Cleaner.Scan(state)))); return 0;
    case "big": Show(files.Big()); return 0;
    case "twice": Show(files.Twice()); return 0;
    case "delete": // looks again first, because only what was just found may be deleted. --gone: also what doesn't fit in the Recycle Bin.
        if (rest.Remove("--big")) files.Big(); else files.Twice();
        var gone = rest.Remove("--gone");
        files.Delete(rest, gone ? rest : []);
        return 0;
    case "updates": Console.Error.WriteLine(Updates.Check(state) ?? "ok"); var s = state.Read(); Show(new { s.Apps, s.Drivers }); return 0;
    case "update": foreach (var u in state.Read().Apps.Where(u => rest.Contains(u.Id))) Console.WriteLine($"{u.Name}: {Updates.Install(u) ?? "updated"}"); return 0;
    case "apps": Show(AppList.All(state.Read().Sizes)); return 0;
    case "uninstall": Console.WriteLine(AppList.Uninstall(rest[0]) ? "gone" : "still there"); return 0;
    case "computer": Show(new { windows = Hardware.Windows(), up = Hardware.Up(), Hardware.Parts, live = Hardware.Live() }); return 0;
    case "startup": Show(StartupList.All()); return 0;
    case "state": Show(state.Read()); return 0;
    default:
        Console.WriteLine("footprint-cli scan | clean <item>… | measure | big | twice | delete [--big] [--gone] <file>… | updates | update <id>… | apps | uninstall <id> | computer | startup | state");
        return 1;
}
