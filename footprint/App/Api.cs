using System.Collections.Concurrent;
using System.Text.Json;
using Footprint.Core;
using Footprint.Windows;

namespace Footprint.App;

/// Everything the pages can ask for. Each call gets JSON and returns something that becomes JSON.
sealed class Api(StateFile state, Action<object> send)
{
    readonly PersonFiles files = new();
    readonly ConcurrentDictionary<string, bool> sites = new();
    readonly SemaphoreSlim one = new(1, 1);

    public object? Call(string method, JsonElement a) => method switch
    {
        "cleanScan" => CleanScan(),
        "clean" => Clean(Ids(a)),
        "autoClean" => Do(() => state.Change(s => _ = a.GetProperty("when").GetString() == "week" ? s.AutoWeek = On(a) : s.AutoFull = On(a))),
        "bigFiles" => new { files = files.Big() },
        "duplicates" => new { files = files.Twice() },
        "deleteFiles" => Do(() => files.Delete(Ids(a), Ids(a, "gone"))),
        "showFile" => Do(() => ShowInExplorer(files.Known(Id(a)))),
        "updates" => UpdateList(),
        "updateCheck" => Updates.Check(state) is { } why ? throw new InvalidOperationException(why) : true,
        "appUpdate" => UpdateApps(Ids(a)),
        "driverHide" => Do(() => state.Change(s => _ = On(a) ? s.Hidden.Add(Id(a)) : s.Hidden.Remove(Id(a)))),
        "weekly" => Do(() => state.Change(s => s.Weekly = On(a))),
        "openWindowsUpdate" => Do(() => Tool.Open(Environment.OSVersion.Version.Build >= 22000 ? "ms-settings:windowsupdate-optionalupdates" : "ms-settings:windowsupdate")),
        "openMaker" => Do(() => Tool.Open(Sites.Maker(a.GetProperty("maker").GetString()!) ?? throw new InvalidOperationException("Footprint doesn't know this maker's website"))),
        "computer" => Computer(),
        "live" => Hardware.Live(),
        "apps" => Apps(),
        "uninstall" => Uninstall(Id(a)),
        "startup" => StartupList.All().Select(s => new { s.Id, Name = s.Name == "SecurityHealth" ? "Windows Security" : s.Name, s.Note, s.On }),
        "startupTurn" => Do(() => StartupList.Turn(Id(a), On(a))),
        _ => throw new InvalidOperationException("Unknown request")
    };

    static object? Do(Action f) { f(); return true; }
    static string Id(JsonElement a) => a.GetProperty("id").GetString()!;
    static bool On(JsonElement a) => a.GetProperty("on").GetBoolean();
    static List<string> Ids(JsonElement a, string name = "ids") => [.. a.GetProperty(name).EnumerateArray().Select(i => i.GetString()!)];

    // ---- cleaning

    object CleanScan()
    {
        var items = Cleaner.Scan(state);
        var s = state.Read();
        return new { last = s.Cleaned, total = s.Total, auto = new { week = s.AutoWeek, full = s.AutoFull }, drive = Drives.All(s, Cleaner.OnC(items)).First(d => d.Name == "Drive " + Path.GetPathRoot(Environment.SystemDirectory)![..2]), items };
    }

    object Clean(List<string> ids)
    {
        var (freed, skipped) = Cleaner.Clean(state, ids, (done, all, name) => send(new { ev = "progress", done, all, name }));
        return new { freed, skipped };
    }

    /// Adds up what fills the drives when that is a day old. The pages are told when it's done.
    public void Measure()
    {
        if (Drives.Known(state.Read())) return;
        Drives.Measure(state);
        send(new { ev = "measured" });
    }

    // ---- updates

    object UpdateList()
    {
        state.Change(s => s.News()); // seen now, so no notification later
        var s = state.Read();
        var (parts, left) = Core.Drivers.Match(Hardware.Parts, s.Drivers);
        var all = parts.Concat(left.Select(u => new Part("Other", u.Model != "" ? u.Model : u.Title, "", "", null, "", []) { Update = u }));
        return new
        {
            @checked = s.Checked, weekly = s.Weekly, winget = Updates.HasWinget, apps = s.Apps,
            parts = all.Select((p, i) => new
            {
                id = p.Update?.Id ?? "part" + i, p.What, p.Name, p.Note, version = Core.Drivers.Shown(p.Name, p.Version), p.Date, p.Maker,
                old = p.Update == null && Sites.Maker(p.Maker) != null && Core.Drivers.Old(p.What, p.Date, DateTime.UtcNow),
                update = p.Update is { } u ? new { version = Core.Drivers.Shown(p.Name, u.Version), date = u.Date } : null, hidden = p.Update != null && s.Hidden.Contains(p.Update.Id)
            })
        };
    }

    object UpdateApps(List<string> ids)
    {
        if (!one.Wait(0)) throw new InvalidOperationException("Footprint is updating apps already");
        try
        {
            var l = state.Read().Apps.Where(u => ids.Contains(u.Id)).ToList();
            var (done, skipped) = (0, new List<Skipped>());
            foreach (var (n, u) in l.Index())
            {
                send(new { ev = "progress", done = n, all = l.Count, name = u.Name });
                if (Updates.Install(u) is { } why) { skipped.Add(new(u.Name, why)); continue; }
                done++;
                state.Change(s => s.Apps.RemoveAll(x => x.Id == u.Id));
            }
            return new { done, skipped };
        }
        finally { one.Release(); }
    }

    // ---- the computer and its apps

    object Computer()
    {
        var items = Cleaner.Scan(state);
        var s = state.Read();
        return new { windows = Hardware.Windows(), up = Hardware.Up(), live = Hardware.Live(), total = s.Total, months = s.LastMonths(DateTime.UtcNow).Select(m => new { m.Name, m.Bytes }), drives = Drives.All(s, Cleaner.OnC(items)) };
    }

    object Apps()
    {
        var l = AppList.All(state.Read().Sizes);
        foreach (var u in l.Select(x => x.Site).OfType<string>().Concat(Sites.Get.Select(g => g.Site))) sites[new Uri(u).AbsoluteUri] = true;
        return new { apps = l, get = Sites.Get.Select(g => new { g.Name, g.What, g.Site, installed = l.Any(x => Sites.Is(x.Name, g)) }) };
    }
    bool Uninstall(string id)
    {
        var name = AppList.All(state.Read().Sizes).FirstOrDefault(x => x.Id == id)?.Name;
        var gone = AppList.Uninstall(id);
        if (gone) state.Change(s => s.Apps.RemoveAll(u => u.Name.TrimEnd('…') is var n && name?.StartsWith(n, StringComparison.OrdinalIgnoreCase) == true)); // no update for an app that is gone
        return gone;
    }
    /// Only addresses from the Apps page are opened.
    public void OpenSite(string url) { if (sites.ContainsKey(url)) Tool.Open(url); }

    static void ShowInExplorer(string path)
    {
        if (!File.Exists(path)) throw new InvalidOperationException("This file is no longer there");
        System.Diagnostics.Process.Start("explorer.exe", $"/select,\"{path}\"")?.Dispose();
    }
}
