using System.Diagnostics;
using Footprint.Core;
using Xunit;

public class EngineTests
{
    sealed class B : Bench;
    readonly B b = new();
    const string App = @"C:\Program Files\App\";

    [Fact] public void Install_records_files_dlls_and_registry_as_proven_and_keeps_the_setup()
    {
        var p = b.Install("VLC", @"C:\Program Files\VideoLAN\VLC", 0, @"C:\Program Files\VideoLAN\VLC\vlc.exe", @"C:\Program Files\VideoLAN\VLC\libvlc.dll", @"C:\Users\E\AppData\Local\Temp\x.tmp");
        var l = b.Store.Items(p.Id);
        Assert.Equal([ItemKind.File, ItemKind.Dll, ItemKind.Registry], l.Select(i => i.Kind).Order());
        Assert.All(l, i => Assert.Equal(Origin.Setup, i.Origin));
        Assert.Equal(@"D:\Installers\VLC-setup.exe", p.Installer);
    }

    [Fact] public void Documents_saved_by_a_program_are_not_recorded_but_its_settings_are()
    {
        b.Install("App", App, 0, App + "app.exe");
        b.E.Started(5, 1, App + "app.exe", b.At(60));
        foreach (var f in new[] { @"D:\Family\letter.docx", @"C:\Users\E\Novel\ch1.txt", @"C:\Users\E\OneDrive - Personal\a.docx", @"D:\Downloads\big.zip" }) b.Make(5, f, 61);
        b.Make(5, @"C:\Users\E\AppData\Roaming\App\s.json", 61);
        b.E.Tick(b.At(70));
        Assert.Equal([App + "app.exe", @"C:\Users\E\AppData\Roaming\App\s.json"], b.Of("App").Where(i => i.Kind == ItemKind.File).Select(i => i.Path));
        Assert.Equal(Origin.Program, b.One("s.json")!.Origin);
    }

    [Fact] public void A_browser_opened_by_a_setup_neither_holds_the_install_nor_adds_files_to_it()
    {
        b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T);
        b.Make(100, App + "a.exe");
        b.E.Started(101, 100, @"C:\Program Files\Google\Chrome\Application\chrome.exe", b.At(2));
        b.E.Stopped(100, b.At(3));
        b.Make(101, @"C:\Users\E\Downloads\holiday.zip", 5);
        b.E.Tick(b.At(20));
        Assert.Single(b.Store.Programs());
        Assert.Null(b.One("holiday.zip"));
    }

    [Fact] public void The_new_program_started_by_its_setup_does_not_keep_the_install_open()
    {
        b.E.Started(100, 1, Bench.Dl + "AppSetup.exe", b.T);
        b.Make(100, App + "app.exe");
        b.E.Started(101, 100, App + "app.exe", b.At(2));
        b.E.Stopped(100, b.At(3));
        b.E.Tick(b.At(20));
        b.Make(101, App + "log.txt", 30); b.E.Tick(b.At(40));
        Assert.Equal(Origin.Program, b.One("log.txt")!.Origin);
    }

    [Fact] public void Children_and_the_windows_installer_service_count_as_the_same_install()
    {
        b.E.Started(100, 1, Bench.Dl + "Setup.exe", b.T);
        b.E.Started(101, 100, @"C:\Users\E\AppData\Local\Temp\is-1\Setup.tmp", b.T);
        b.E.Started(102, 101, @"C:\Windows\System32\msiexec.exe", b.T);
        b.E.Started(103, 2, @"C:\Windows\System32\msiexec.exe", b.T); // the service, which stays running for minutes afterwards
        b.E.Started(104, 103, @"C:\Windows\System32\msiexec.exe", b.T);
        b.Make(101, App + "a.exe"); b.Make(103, App + "b.dll"); b.Make(104, App + "c.dll");
        foreach (var i in new[] { 100, 101, 102 }) b.E.Stopped(i, b.At(3));
        b.E.Tick(b.At(5)); Assert.Empty(b.Store.Programs());
        b.E.Tick(b.At(12)); Assert.Equal(3, b.Store.Items(b.Store.Programs().Single().Id).Count);
    }

    [Fact] public void Files_from_the_service_during_two_msi_installs_are_not_proof()
    {
        b.E.Started(100, 1, @"C:\Windows\System32\msiexec.exe", b.T); b.E.Started(200, 1, @"C:\Windows\System32\msiexec.exe", b.T);
        b.E.Started(103, 2, @"C:\Windows\System32\msiexec.exe", b.T);
        b.Make(103, App + "b.dll");
        b.E.Stopped(100, b.At(3)); b.E.Stopped(200, b.At(3)); b.E.Tick(b.At(20));
        Assert.Equal(Origin.Unsure, b.One("b.dll")!.Origin);
    }

    [Theory] [InlineData(@"C:\Windows\explorer.exe")] [InlineData(@"C:\Windows\System32\dllhost.exe")] [InlineData(@"C:\Program Files\7-Zip\7zFM.exe")]
    public void Files_copied_in_by_hand_are_yours(string by)
    {
        b.Install("App", App, 0, App + "app.exe");
        b.E.Seed(7, 1, by); b.Make(7, App + "mod.pak", 60); b.E.Tick(b.At(70));
        Assert.Equal((Origin.You, "You"), (b.One("mod.pak")!.Origin, b.One("mod.pak")!.AddedBy));
    }
    [Fact] public void A_file_from_some_other_program_is_not_proof()
    {
        b.Install("App", App, 0, App + "app.exe");
        b.E.Seed(7, 1, @"C:\Windows\System32\notepad.exe"); b.Make(7, App + "n.txt", 60); b.E.Tick(b.At(70));
        Assert.Equal((Origin.Other, "notepad.exe"), (b.One("n.txt")!.Origin, b.One("n.txt")!.AddedBy));
    }
    [Fact] public void Loose_files_of_unknown_programs_are_ignored() { b.E.Seed(7, 1, @"C:\x\y.exe"); b.Make(7, @"C:\Program Files\Z\a", 1); b.E.Tick(b.At(9)); Assert.Empty(b.Store.Programs()); }

    [Fact] public void A_file_replaced_by_rename_was_there_before()
    {
        const string f = App + "shared.dll"; b.Pc.Files.Add(f); b.Pc.Made[f] = b.T.AddDays(-9);
        b.E.Started(100, 1, Bench.Dl + "setup.exe", b.T); b.E.Renamed(100, f, b.At(1)); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20));
        Assert.True(b.One("shared.dll")!.Before);
    }
    [Fact] public void A_file_with_an_old_date_that_was_written_is_only_a_guess()
    {
        const string f = App + "old.ini"; b.Pc.Made[f] = b.T.AddDays(-9);
        b.E.Started(100, 1, Bench.Dl + "setup.exe", b.T); b.Make(100, f); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20));
        Assert.Equal((false, Origin.Unsure), (b.One("old.ini")!.Before, b.One("old.ini")!.Origin));
    }

    const string Wow = @"C:\Games\World of Warcraft", AddOns = Wow + @"\_retail_\Interface\AddOns\";
    [Fact] public void Wow_addons_get_their_name_and_who_added_them()
    {
        b.Install("WoW", Wow, 0, Wow + @"\wow.exe"); b.Install("CurseForge", @"C:\Curse", 100, @"C:\Curse\CurseForge.exe");
        b.Pc.Text[AddOns + @"Details\Details.toc"] = "## Title: |cffff8800Details!|r\r\n";
        b.E.Started(5, 1, @"C:\Curse\CurseForge.exe", b.At(200));
        b.Make(5, AddOns + @"Details\core.lua", 201); b.Make(5, AddOns + @"Details_Options\x.lua", 201); b.Make(1, AddOns + @"MyBars\MyBars.lua", 201);
        b.E.Tick(b.At(210));
        var kids = b.Store.Children(b.Named("WoW").Id);
        Assert.Equal([("Details!", "CurseForge"), ("MyBars", "You")], kids.Select(k => (k.Name, k.AddedBy)));
        Assert.Equal([Origin.Setup, Origin.Setup], b.Store.Items(kids[0].Id).Select(i => i.Origin));
    }
    [Fact] public void A_folder_moved_in_is_read_file_by_file()
    {
        b.Install("WoW", Wow, 0, Wow + @"\wow.exe");
        b.Pc.Folders.Add(AddOns + "Bars"); b.Pc.Files.UnionWith([AddOns + @"Bars\Bars.toc", AddOns + @"Bars\a.lua"]);
        b.E.Renamed(1, AddOns + "Bars", b.At(60)); b.E.Tick(b.At(70));
        Assert.Equal(2, b.Of("Bars").Count); Assert.All(b.Of("Bars"), i => Assert.Equal(Origin.You, i.Origin));
    }

    const string Steam = @"C:\Program Files (x86)\Steam";
    void SteamPc() { b.Install("Steam", Steam, 0, Steam + @"\steam.exe"); b.Pc.Manifests = ["\"AppState\"\n{\n\"appid\" \"294100\"\n\"name\" \"RimWorld\"\n\"installdir\" \"RimWorldDir\"\n}"]; b.E.Started(5, 1, Steam + @"\steam.exe", b.At(50)); }
    [Fact] public void Steam_games_workshop_and_mods_nest_also_in_a_library_on_another_drive()
    {
        SteamPc(); const string lib = @"D:\SteamLibrary\steamapps\";
        b.Make(5, lib + @"downloading\294100\part", 50); b.Pc.Made[lib + @"common\RimWorldDir\game.exe"] = b.T.AddHours(-2); // staged for two hours, then moved
        b.Pc.Files.Add(lib + @"common\RimWorldDir\game.exe"); b.E.Renamed(5, lib + @"common\RimWorldDir\game.exe", b.At(51));
        b.Make(5, lib + @"workshop\content\294100\2009\About.xml", 51); b.Make(1, lib + @"common\RimWorldDir\Mods\Mine\a.xml", 51);
        b.E.Tick(b.At(60));
        var game = b.Store.Children(b.Named("Steam").Id).Single();
        Assert.Equal(("RimWorld", "Steam", ProgramKind.Game), (game.Name, game.AddedBy, game.Kind));
        Assert.Equal((Origin.Setup, false), (b.Store.Items(game.Id).Single().Origin, b.Store.Items(game.Id).Single().Before));
        Assert.Equal(2, b.Store.Children(game.Id).Count);
        Assert.Equal(Origin.You, b.Of("Mine").Single().Origin); Assert.Null(b.One("part"));
    }
    [Fact] public void What_a_game_writes_itself_is_not_proof()
    {
        SteamPc(); const string g = Steam + @"\steamapps\common\RimWorldDir\";
        b.Make(5, g + "game.exe", 51); b.E.Tick(b.At(60));
        b.E.Started(6, 5, g + "game.exe", b.At(70)); b.Make(6, g + "world1.rws", 71); b.E.Tick(b.At(80));
        Assert.Equal(Origin.Program, b.One("world1.rws")!.Origin);
    }

    [Fact] public void An_uninstalled_program_disappears_with_its_keys()
    {
        b.Install("App", App, 0, App + "app.exe");
        b.Pc.Files.Clear(); b.Pc.Things.Clear(); b.E.Deleted(App + "app.exe"); b.E.Tick(b.At(30)); b.E.Tick(b.At(50));
        Assert.Empty(b.Store.Programs()); Assert.Contains(b.Store.History(), h => h.What.StartsWith("Gone"));
    }
    [Fact] public void Prune_drops_what_went_away_while_off_but_not_on_an_unplugged_drive()
    {
        b.Install("App", App, 0, App + "app.exe"); b.Install("Usb", @"E:\Usb", 100, @"E:\Usb\u.exe");
        b.Pc.Files.Clear(); b.Pc.Things.Clear(); b.Pc.NoDrive.Add("E:"); b.Pc.Things.Add(Bench.Key("Usb"));
        b.E.Prune(b.At(200)); b.E.Tick(b.At(201)); b.E.Tick(b.At(220));
        Assert.Equal("Usb", b.Store.Programs().Single().Name); Assert.Equal(2, b.Of("Usb").Count);
    }

    [Fact] public void Files_are_saved_while_another_program_never_stops_writing()
    {
        b.Install("App", App, 0, App + "app.exe"); b.E.Seed(9, 1, @"C:\x\busy.exe"); b.Make(1, App + "mod.pak", 100);
        for (var i = 0; i < 30; i++) { b.E.Created(9, $@"C:\cache\{i}", b.At(100 + i)); b.E.Tick(b.At(100 + i)); }
        Assert.NotNull(b.One("mod.pak"));
    }
    [Fact] public void Tens_of_thousands_of_events_take_seconds_at_most()
    {
        var w = Stopwatch.StartNew(); const int n = 40000;
        b.E.Started(100, 1, Bench.Dl + "big-setup.exe", b.T); for (var i = 0; i < n; i++) b.Make(100, $@"C:\Program Files\Big\{i}.dat"); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20));
        Assert.Equal(n, b.Store.Count(b.Store.Programs().Single().Id));
        SteamPc(); for (var i = 0; i < n; i++) b.Make(5, $@"{Steam}\steamapps\common\RimWorldDir\{i}", 60); b.E.Tick(b.At(70));
        b.Pc.Files.Clear(); for (var i = 0; i < n; i++) b.E.Deleted($@"C:\Program Files\Big\{i}.dat"); b.E.Tick(b.At(80));
        Assert.True(w.Elapsed < TimeSpan.FromSeconds(15), w.Elapsed.ToString());
    }

    [Fact] public void Closing_saves_an_unfinished_install_and_says_so()
    {
        b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T); b.Make(100, App + "a.exe"); b.E.Close(b.At(3));
        Assert.False(b.Store.Programs().Single().Complete);
    }
    [Fact] public void Lost_events_are_remembered() { b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T); b.E.EventsLost(); b.Make(100, App + "a.exe"); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20)); Assert.False(b.Store.Programs().Single().Complete); }

    [Fact] public void Opening_a_program_counts_as_use_but_a_service_does_not()
    {
        var id = b.Install("App", App, 0, App + "app.exe", App + "svc.exe").Id;
        b.E.Started(5, 2, App + "svc.exe", b.At(60)); Assert.Empty(b.Store.LastUsed());
        b.E.Started(6, 1, App + "app.exe", b.At(70)); Assert.Equal(b.At(70), b.Store.LastUsed()[id]);
    }
    [Fact] public void Updates_a_program_fetches_itself_are_not_saved_as_installers()
    {
        b.Install("App", App, 0, App + "app.exe"); b.Pc.Kept.Clear();
        b.E.Started(5, 1, App + "app.exe", b.At(60)); b.E.Started(6, 5, @"C:\Users\E\AppData\Local\Temp\App-setup.exe", b.At(61));
        b.E.Started(7, 2, @"C:\Program Files\Z\Installer\setup.exe", b.At(61));
        Assert.Empty(b.Pc.Kept);
    }
    [Fact] public void Downloads_are_noted_when_they_arrive()
    {
        var got = new List<string>(); b.E.Downloaded += got.Add; b.E.Seed(9, 1, @"C:\x\chrome.exe");
        b.Make(9, Bench.Dl + "a.zip.crdownload"); b.Pc.Files.Remove(Bench.Dl + "a.zip.crdownload"); b.Pc.Files.Add(Bench.Dl + "a.zip"); b.E.Renamed(9, Bench.Dl + "a.zip", b.At(2)); b.E.Tick(b.At(9));
        Assert.Equal([Bench.Dl + "a.zip"], got);
    }
    [Fact] public void An_uninstaller_is_not_an_install() { b.E.Started(100, 1, Bench.Dl + "uninstall.exe", b.T); Assert.False(b.E.Busy); }
}
