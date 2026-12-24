using System.Text.Json;
using Footprint.Core;
using Xunit;

/// Real files in a temp folder: C:\a\b is kept at <temp>/C/a/b.
public sealed class RemoverTests : IDisposable
{
    sealed class TestDisk(string root) : Disk(p => Path.Combine([root, .. p.Replace(":", "").Split('\\')]))
    {
        public long Space = long.MaxValue; public string? CantCopy, CantDelete;
        public override long Free(string folder) => Space;
        public override void Copy(string from, string to) { if (from == CantCopy) throw new IOException("in use"); base.Copy(from, to); }
        public override void Delete(string path) { if (path == CantDelete) throw new UnauthorizedAccessException("in use"); base.Delete(path); }
        public string Real(string p) => Path.Combine([root, .. p.Replace(":", "").Split('\\')]);
    }
    sealed class Sys : ISystemItems
    {
        public Dictionary<string, string> Now = new(StringComparer.OrdinalIgnoreCase); public string? Refuse;
        public bool Exists(Item x) => Now.ContainsKey(x.Path);
        public string Export(Item x) => Now[x.Path];
        public void Delete(Item x) { if (x.Path == Refuse) throw new System.Security.SecurityException("not allowed"); Now.Remove(x.Path); }
        public void Restore(Item x, string saved) => Now[x.Path] = saved;
    }
    readonly string dir = Directory.CreateTempSubdirectory().FullName, backups;
    readonly DateTime t = new(2026, 12, 22, 12, 0, 0, DateTimeKind.Utc);
    readonly Store store = new(":memory:"); readonly TestDisk disk; readonly Sys sys = new(); readonly Remover r;
    public RemoverTests() { backups = Path.Combine(dir, "Backups"); disk = new(dir); r = new(store, sys, disk, backups); }
    public void Dispose() { store.Dispose(); Directory.Delete(dir, true); }

    const string A = @"C:\Program Files\App\", Key = @"HKLM\Software\AppKey";
    Item F(string p, Origin o = Origin.Setup, string text = "x") { var f = disk.Real(p); Directory.CreateDirectory(Path.GetDirectoryName(f)!); File.WriteAllText(f, text); return new(Rules.KindOf(p), p, o, o == Origin.You ? "You" : "s", t); }
    Item K(string p, ItemKind k = ItemKind.Registry, Origin o = Origin.Setup) { sys.Now[p] = "data of " + p; return new(k, p, o, "s", t); }
    TrackedProgram P(string name, string folder, params Item[] items) { var p = store.Save(new() { Name = name, Folder = folder, AddedBy = "You", InstalledAt = t }); store.Add(p.Id, items); return p; }
    HashSet<string> Ticks(TrackedProgram p) => r.Plan(p.Id).Where(l => l.Tick).Select(l => l.Item.Path).ToHashSet(StringComparer.OrdinalIgnoreCase);
    bool There(string p) => File.Exists(disk.Real(p));

    [Fact] public void Only_proven_things_are_ticked()
    {
        var p = P("App", A, F(A + "a.exe"), F(A + "log", Origin.Program), F(A + "mod", Origin.You), F(A + "o", Origin.Other), F(A + "u", Origin.Unsure), F(@"D:\Family\letter.docx"), K(Key), K("Svc", ItemKind.Service, Origin.Unsure));
        store.Add(p.Id, [new(ItemKind.File, A + "gone.txt", Origin.Setup, "", t)]);
        var plan = r.Plan(p.Id);
        Assert.Equal([A + "a.exe", Key], plan.Where(l => l.Tick).Select(l => l.Item.Path));
        Assert.Equal([@"D:\Family\letter.docx", "Svc"], plan.Where(l => l.Lock != null).Select(l => l.Item.Path));
        Assert.Equal(8, plan.Count);
    }
    [Fact] public void A_mod_you_added_is_ticked_when_you_remove_the_mod_but_not_with_its_game()
    {
        var g = P("Game", @"D:\Games\G", F(@"D:\Games\G\g.exe"));
        var m = store.Save(new() { Name = "Mine", Folder = @"D:\Games\G\Mods\Mine", Kind = ProgramKind.Mod, ParentId = g.Id, AddedBy = "You" }); store.Add(m.Id, [F(@"D:\Games\G\Mods\Mine\a", Origin.You)]);
        Assert.Single(Ticks(m)); Assert.Equal([@"D:\Games\G\g.exe"], Ticks(g)); Assert.Equal(2, r.Plan(g.Id).Count);
    }
    [Fact] public void Games_in_another_folder_are_not_ticked_with_their_launcher()
    {
        var s = P("Steam", @"C:\Steam", F(@"C:\Steam\steam.exe")); var g = store.Save(new() { Name = "G", Folder = @"D:\Lib\G", Kind = ProgramKind.Game, ParentId = s.Id, AddedBy = "Steam" }); store.Add(g.Id, [F(@"D:\Lib\G\g.exe")]);
        Assert.Equal([@"C:\Steam\steam.exe"], Ticks(s)); Assert.Single(Ticks(g));
    }
    [Fact] public void Things_of_two_programs_and_keys_with_another_program_inside_are_locked()
    {
        var a = P("A", A, F(A + "s.dll"), K(@"HKLM\Software\Google")); P("B", @"C:\B", new Item(ItemKind.Dll, A + "s.dll", Origin.Setup, "", t), K(@"HKLM\Software\Google\Drive"));
        Assert.Empty(Ticks(a));
    }

    [Fact] public void Remove_deletes_what_was_chosen_and_undo_brings_everything_back()
    {
        var p = P("App", A, F(A + @"sub\a.exe", text: "hello"), F(A + "mod", Origin.You), K(Key));
        var done = r.Remove(p.Id, Ticks(p));
        Assert.Equal(2, done.Deleted); Assert.Empty(done.Failed); Assert.False(There(A + @"sub\a.exe")); Assert.False(Directory.Exists(disk.Real(A + "sub"))); Assert.True(There(A + "mod")); Assert.Empty(sys.Now);
        Assert.Null(store.Get(p.Id)); Assert.Equal([A + "mod"], done.Kept.Select(k => k.Path));
        var other = store.Save(new() { Name = "Later" });
        Assert.Empty(r.Restore(done.Backup!));
        Assert.Equal("hello", File.ReadAllText(disk.Real(A + @"sub\a.exe"))); Assert.Equal("data of " + Key, sys.Now[Key]);
        Assert.Equal("App", store.Get(p.Id)!.Name); Assert.Equal(3, store.Count(p.Id)); Assert.Equal(0, store.Count(other.Id));
    }
    [Fact] public void Mods_come_back_as_mods()
    {
        var g = P("Game", @"D:\Games\G", F(@"D:\Games\G\g.exe")); var m = store.Save(new() { Name = "Mod", Folder = @"D:\Games\G\Mods\M", Kind = ProgramKind.Mod, ParentId = g.Id }); store.Add(m.Id, [F(@"D:\Games\G\Mods\M\a")]);
        var done = r.Remove(g.Id, Ticks(g)); Assert.Empty(store.Programs());
        r.Restore(done.Backup!); Assert.Equal("Mod", store.Children(g.Id).Single().Name); Assert.Equal(1, store.Count(m.Id));
    }
    [Fact] public void Nothing_locked_or_unknown_can_be_deleted_whatever_the_page_sends()
    {
        var p = P("App", A, F(A + "a.exe"), F(@"D:\Family\letter.docx"));
        Assert.Throws<InvalidOperationException>(() => r.Remove(p.Id, new HashSet<string> { @"D:\Family\letter.docx" }));
        Assert.Throws<InvalidOperationException>(() => r.Remove(p.Id, new HashSet<string> { @"C:\other" }));
        Assert.True(There(A + "a.exe")); Assert.Empty(r.Backups());
    }
    [Fact] public void When_a_backup_fails_nothing_is_deleted()
    {
        var p = P("App", A, F(A + "a.exe"), F(A + "b.exe"), K(Key)); disk.CantCopy = A + "b.exe";
        Assert.Throws<IOException>(() => r.Remove(p.Id, Ticks(p)));
        Assert.True(There(A + "a.exe")); Assert.Single(sys.Now); Assert.Empty(r.Backups()); Assert.Empty(Directory.GetDirectories(backups));
    }
    [Fact] public void Too_little_space_stops_it_before_anything_is_copied()
    {
        var p = P("App", A, F(A + "a.exe")); disk.Space = 1000;
        Assert.Contains("space", Assert.Throws<IOException>(() => r.Remove(p.Id, Ticks(p))).Message); Assert.True(There(A + "a.exe"));
    }
    [Fact] public void One_thing_that_cant_be_deleted_does_not_stop_the_rest()
    {
        var p = P("App", A, F(A + "a.exe"), F(A + "b.exe"), K(Key)); (disk.CantDelete, sys.Refuse) = (A + "a.exe", Key);
        var done = r.Remove(p.Id, Ticks(p));
        Assert.Equal([A + "a.exe", Key], done.Failed.Select(f => f.Path).Order()); Assert.False(There(A + "b.exe"));
        Assert.NotNull(store.Get(p.Id)); Assert.Equal(2, store.Count(p.Id));
    }
    [Fact] public void A_file_below_a_linked_folder_is_left_alone()
    {
        Directory.CreateDirectory(Path.Combine(dir, "precious")); File.WriteAllText(Path.Combine(dir, "precious", "a.txt"), "x"); Directory.CreateDirectory(disk.Real(@"C:\Program Files\App"));
        Directory.CreateSymbolicLink(disk.Real(A + "link"), Path.Combine(dir, "precious"));
        var p = P("App", A); store.Add(p.Id, [new(ItemKind.File, A + @"link\a.txt", Origin.Setup, "", t)]);
        var done = r.Remove(p.Id, Ticks(p)); Assert.Single(done.Failed); Assert.True(File.Exists(Path.Combine(dir, "precious", "a.txt")));
    }
    [Fact] public void Nothing_left_forgets_the_program_without_a_backup() { var p = P("App", A, new Item(ItemKind.File, A + "gone", Origin.Setup, "", t)); var done = r.Remove(p.Id, new HashSet<string>()); Assert.Null(done.Backup); Assert.Null(store.Get(p.Id)); }
    [Fact] public void Choosing_nothing_keeps_the_program_listed() { var p = P("App", A, F(A + "a.exe")); r.Remove(p.Id, new HashSet<string>()); Assert.NotNull(store.Get(p.Id)); }
    [Fact] public void Tells_how_far_it_is() { var p = P("App", A, F(A + "a.exe"), F(A + "b.exe")); var seen = new List<(int, int)>(); r.Remove(p.Id, Ticks(p), (a, b) => seen.Add((a, b))); Assert.Equal((4, 4), seen[^1]); }

    [Fact] public void An_unfinished_backup_never_hides_the_others()
    {
        var p = P("App", A, F(A + "a.exe")); var done = r.Remove(p.Id, Ticks(p));
        Directory.CreateDirectory(Path.Combine(backups, "20200101-000000-000-1.partial")); File.WriteAllText(Path.Combine(backups, "20200101-000000-000-1.partial", "0.bin"), "xx");
        Directory.CreateDirectory(Path.Combine(backups, "bad")); File.WriteAllText(Path.Combine(backups, "bad", "backup.json"), "{ nope");
        var l = r.Backups(); Assert.Equal(3, l.Count); Assert.Equal(2, l.Count(b => b.Broken)); Assert.Equal(done.Backup, l.Single(b => !b.Broken).Folder);
        Assert.Empty(r.Restore(done.Backup!)); r.DeleteBackup("bad"); Assert.Equal(2, r.Backups().Count);
    }
    [Theory] [InlineData("..")] [InlineData("")] [InlineData("a/b")] [InlineData(@"a\b")] [InlineData(@"C:")]
    public void Backup_names_stay_inside_their_folder(string n) => Assert.Throws<InvalidOperationException>(() => r.DeleteBackup(n));
    [Fact] public void Files_that_exist_again_are_not_overwritten() { var p = P("App", A, F(A + "a.txt", text: "old")); var done = r.Remove(p.Id, Ticks(p)); F(A + "a.txt", text: "new"); Assert.Empty(r.Restore(done.Backup!)); Assert.Equal("new", File.ReadAllText(disk.Real(A + "a.txt"))); }
    [Fact] public void Backups_of_the_first_version_can_still_be_put_back()
    {
        var d = Path.Combine(backups, "20261222-1"); Directory.CreateDirectory(d); File.WriteAllText(Path.Combine(d, "0.bin"), "x");
        File.WriteAllText(Path.Combine(d, "backup.json"), JsonSerializer.Serialize(new { Program = new { Id = 1, Name = "Was", Kind = 0, InstalledAt = t }, At = t, Entries = new[] { new { Kind = 0, Path = A + "w.txt", AddedBy = "s", At = t, Saved = "0.bin" } } }));
        Assert.Equal(("Was", 1), (r.Backups().Single().Name, r.Backups().Single().Count)); Assert.Empty(r.Restore("20261222-1")); Assert.True(There(A + "w.txt")); Assert.Empty(store.Programs());
    }

    [Fact] public void Putting_back_after_installing_again_does_not_make_two_programs()
    {
        var p = P("App", A, F(A + "a.exe"), K(Key)); var done = r.Remove(p.Id, Ticks(p));
        var q = P("App", A, F(A + "a.exe"), K(Key)); r.Restore(done.Backup!);
        Assert.Equal(q.Id, store.Programs().Single().Id); Assert.Equal(2, Ticks(q).Count);
    }
    [Fact] public void Games_stay_listed_when_their_launcher_goes()
    {
        var s = P("Steam", @"C:\Steam", F(@"C:\Steam\steam.exe")); var g = store.Save(new() { Name = "G", Folder = @"D:\Lib\G", Kind = ProgramKind.Game, ParentId = s.Id, AddedBy = "Steam" }); store.Add(g.Id, [F(@"D:\Lib\G\g.exe")]);
        Assert.False(r.Remove(s.Id, Ticks(s)).StillListed);
        Assert.Null(store.Get(s.Id)); Assert.Null(store.Get(g.Id)!.ParentId); Assert.Equal(1, store.Count(g.Id));
    }
    [Fact] public void Deleting_nothing_keeps_a_program_with_only_doubtful_things_listed()
    {
        var p = P("App", A, F(A + "log", Origin.Program)); Assert.True(r.Remove(p.Id, new HashSet<string>()).StillListed); Assert.NotNull(store.Get(p.Id));
    }
    [Fact] public void A_plan_with_thousands_of_keys_is_quick()
    {
        var big = store.Save(new() { Name = "Big" }); store.Add(big.Id, Enumerable.Range(0, 100_000).Select(i => new Item(ItemKind.File, $@"D:\Big\{i}", Origin.Setup, "s", t)));
        var p = store.Save(new() { Name = "P" }); store.Add(p.Id, Enumerable.Range(0, 2000).Select(i => K($@"HKLM\Software\Classes\CLSID\{{{i}}}")));
        var w = System.Diagnostics.Stopwatch.StartNew(); Assert.Equal(2000, Ticks(p).Count); Assert.True(w.Elapsed < TimeSpan.FromSeconds(3), w.Elapsed.ToString());
    }

    [Fact] public void Steam_games_are_recognised_while_steam_has_them()
    {
        string[] acf = ["\"appid\" \"294100\"\n\"installdir\" \"Rim\""]; var g = new TrackedProgram { Kind = ProgramKind.Game, Folder = @"D:\L\steamapps\common\Rim" };
        Assert.Equal("294100", Nested.SteamId(g, _ => acf)); Assert.Null(Nested.SteamId(g, _ => [])); Assert.Null(Nested.SteamId(new() { Folder = @"D:\L\steamapps\common\Rim" }, _ => acf));
    }
}
