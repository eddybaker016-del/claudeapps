using Footprint.Core;
using Microsoft.Data.Sqlite;
using Xunit;

public sealed class StoreTests : IDisposable
{
    readonly DateTime t = new(2026, 12, 22, 12, 0, 0, DateTimeKind.Utc);
    readonly string dir = Directory.CreateTempSubdirectory().FullName;
    readonly Store s = new(":memory:");
    public void Dispose() { s.Dispose(); Directory.Delete(dir, true); }
    Item F(string p, Origin o = Origin.Setup) => new(ItemKind.File, p, o, "x", t);

    [Fact] public void The_number_of_a_forgotten_program_is_never_used_again()
    {
        var a = s.Save(new() { Name = "A" }).Id; s.Forget(a);
        Assert.NotEqual(a, s.Save(new() { Name = "B" }).Id);
    }
    [Fact] public void A_program_can_come_back_with_its_old_number() { var a = s.Save(new() { Name = "A" }); s.Forget(a.Id); s.Bring(a); Assert.Equal("A", s.Get(a.Id)!.Name); }
    [Fact] public void Writing_for_a_program_that_was_just_forgotten_is_harmless()
    {
        var a = s.Save(new() { Name = "A" }).Id; s.Forget(a);
        s.Add(a, [F(@"C:\A\a")]); s.Used(a, t); s.Alert(a, "A", ItemKind.Service, "Svc", t);
        Assert.Empty(s.Owners(@"C:\A\a")); Assert.Empty(s.LastUsed()); Assert.Null(s.Alerts().Single().Program);
    }
    [Fact] public void First_record_wins_but_proof_replaces_a_guess()
    {
        var a = s.Save(new() { Name = "A" }).Id;
        s.Add(a, [F(@"C:\A\you", Origin.You), F(@"C:\A\guess", Origin.Unsure)]);
        s.Add(a, [F(@"C:\A\YOU"), F(@"C:\A\guess")]);
        Assert.Equal([Origin.Setup, Origin.You], s.Items(a).Select(i => i.Origin));
    }
    [Fact] public void Deepest_folder_owns_a_path_and_old_records_own_nothing()
    {
        s.Save(new() { Name = "Old", Folder = @"C:\G\M", Old = true }); s.Save(new() { Name = "G", Folder = @"C:\G" });
        Assert.Equal("G", s.OwnerOfFolder(@"C:\G\M\x")!.Name);
        var m = s.Save(new() { Name = "M", Folder = @"C:\g\m" });
        Assert.Equal("M", s.OwnerOfFolder(@"C:\G\M\x")!.Name);
        m.Folder = @"C:\Z"; s.Save(m);
        Assert.Equal("G", s.OwnerOfFolder(@"C:\G\M\x")!.Name);
    }
    [Fact] public void Owners_leave_out_old_records()
    {
        var o = s.Save(new() { Name = "Old", Old = true }).Id; var n = s.Save(new() { Name = "N" }).Id;
        s.Add(o, [F(@"C:\a")]); s.Add(n, [F(@"C:\a")]);
        Assert.Equal([n], s.Owners(@"C:\A"));
    }
    [Fact] public void Removing_many_paths_tells_who_lost_something()
    {
        var a = s.Save(new() { Name = "A" }).Id; s.Add(a, Enumerable.Range(0, 5000).Select(i => F($@"C:\A\{i}")));
        Assert.Equal([a], s.RemovePaths(Enumerable.Range(0, 4999).Select(i => $@"c:\a\{i}")));
        Assert.Equal(1, s.Count(a));
    }
    [Fact] public void Someone_else_under_a_registry_key()
    {
        var a = s.Save(new() { Name = "A" }).Id; var b = s.Save(new() { Name = "B" }).Id;
        s.Add(b, [new(ItemKind.Registry, @"HKLM\Software\Google\Drive", Origin.Setup, "", t)]);
        s.Save(new() { Name = "Old", Old = true });
        Assert.Contains(@"HKLM\Software\google", s.KeysAboveOthers([a])); Assert.DoesNotContain(@"HKLM\Software\Google", s.KeysAboveOthers([b])); Assert.DoesNotContain(@"HKLM\Software\Goo", s.KeysAboveOthers([a]));
    }
    [Fact] public void A_damaged_file_is_let_go_so_it_can_be_put_aside()
    {
        var f = Path.Combine(dir, "bad.db"); File.WriteAllText(f, new string('n', 5000));
        Assert.Throws<SqliteException>(() => new Store(f));
        if (OperatingSystem.IsLinux()) Assert.DoesNotContain(Directory.GetFiles("/proc/self/fd"), x => new FileInfo(x).LinkTarget == f); else File.Move(f, f + ".aside");
    }
    [Fact] public void Remembers_saved_installers_by_content() { s.KeptInstaller("AB12", "a.exe"); Assert.Equal("a.exe", s.InstallerWith("AB12")); Assert.Equal("AB12", s.HashOf("A.EXE")); s.ForgetInstaller("a.exe"); Assert.Null(s.HashOf("a.exe")); }

    [Fact] public void Import_brings_the_old_lists_for_viewing_only_and_once()
    {
        var old = Path.Combine(dir, "footprint.db");
        using (var c = new SqliteConnection($"Data Source={old};Pooling=False"))
        {
            c.Open(); using var q = c.CreateCommand();
            q.CommandText = """
                CREATE TABLE program(id INTEGER PRIMARY KEY, parent INTEGER, kind INT, name TEXT, folder TEXT, addedBy TEXT, at TEXT, installer TEXT, ukey TEXT, ucmd TEXT, complete INT);
                CREATE TABLE item(program INTEGER, kind INT, path TEXT, addedBy TEXT, at TEXT, replaced INT);
                CREATE TABLE history(at TEXT, program TEXT, what TEXT); CREATE TABLE setting(name TEXT, value TEXT);
                CREATE TABLE net(exe TEXT, month TEXT, bytes INT); CREATE TABLE download(path TEXT, url TEXT, at TEXT, bytes INT);
                INSERT INTO program VALUES(5,NULL,0,'Steam','C:\Steam','You','2026-12-20T10:00:00.0000000Z','','k','u.exe',1),(9,5,1,'Game','C:\Steam\g','Steam','2026-12-20T10:00:00.0000000Z','','','',1);
                INSERT INTO item VALUES(9,0,'C:\Steam\g\a','Steam','2026-12-20T10:00:00.0000000Z',0);
                INSERT INTO history VALUES('2026-12-20T10:00:00.0000000Z','Steam','Installed'); INSERT INTO setting VALUES('installers','D:\Setups');
                INSERT INTO net VALUES('C:\a.exe','2026-12',5); INSERT INTO download VALUES('C:\d.zip','','2026-12-20T10:00:00.0000000Z',7);
                """;
            q.ExecuteNonQuery();
        }
        Assert.True(s.Import(old)); Assert.False(s.Import(old));
        var game = s.Programs().Single(p => p.Name == "Game");
        Assert.True(game.Old); Assert.Equal("", game.UninstallCommand);
        Assert.Equal("Steam", s.Get(game.ParentId!.Value)!.Name);
        Assert.Equal(Origin.Unsure, s.Items(game.Id).Single().Origin);
        Assert.Equal(@"D:\Setups", s.Setting("installers"));
        Assert.Single(s.History()); Assert.Single(s.Downloads()); Assert.Single(s.Traffic(t));
    }
    [Fact] public void A_missing_or_broken_old_file_is_skipped() { Assert.False(s.Import(Path.Combine(dir, "no.db"))); File.WriteAllText(Path.Combine(dir, "bad.db"), "nonsense"); Assert.False(s.Import(Path.Combine(dir, "bad.db"))); Assert.Empty(s.Programs()); }
}
