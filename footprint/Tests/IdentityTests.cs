using Footprint.Core;
using Xunit;

public class IdentityTests
{
    sealed class B : Bench;
    readonly B b = new();
    const string Pf = @"C:\Program Files\";

    [Theory]
    [InlineData(@"C:\Program Files\Vendor\Photo", @"C:\Program Files\Vendor\Photo\p.exe", @"C:\Program Files\Vendor\Photo\x\a.dll")]
    [InlineData(@"C:\Program Files\Google\Chrome", @"C:\Program Files\Google\Chrome\Application\chrome.exe")]
    [InlineData(@"C:\Program Files\App", @"C:\Program Files\App\bin\a.exe", @"C:\Program Files\App\bin\b.dll")]
    [InlineData(@"D:\Games\A", @"D:\Games\A\p.exe", @"C:\Users\E\AppData\Roaming\A\x")]
    [InlineData(@"C:\Users\E\AppData\Local\Discord", @"C:\Users\E\AppData\Local\Discord\Update.exe", @"C:\Users\E\AppData\Local\Discord\app-1\d.exe")]
    [InlineData("", @"C:\Windows\System32\x.dll")] [InlineData("", @"C:\Users\E\Documents\x.txt")]
    public void Main_folder(string folder, params string[] files) => Assert.Equal(folder, Identity.MainFolder(files));

    [Fact] public void Two_programs_of_one_vendor_stay_apart() { b.Install("PhotoApp", "", 0, Pf + @"Vendor\Photo\p.exe"); b.Install("VideoApp", "", 60, Pf + @"Vendor\Video\v.exe"); Assert.Equal(["PhotoApp", "VideoApp"], b.Store.Programs().Select(p => p.Name)); }
    [Fact] public void Vendor_files_side_by_side_stay_apart() { b.Install("PhotoApp", "", 0, Pf + @"Vendor\p.exe"); b.Install("VideoApp", "", 60, Pf + @"Vendor\v.exe"); Assert.Equal(2, b.Store.Programs().Count); }
    [Fact] public void Two_games_in_one_games_folder_stay_apart() { b.Install("GameA", @"D:\Games", 0, @"D:\Games\A\a.exe"); b.Install("GameB", @"D:\Games", 60, @"D:\Games\B\b.exe"); Assert.Equal([@"D:\Games\A", @"D:\Games\B"], b.Store.Programs().Select(p => p.Folder)); }

    [Fact] public void Two_setups_at_once_each_get_their_own_things()
    {
        b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T); b.E.Started(200, 1, Bench.Dl + "b-setup.exe", b.T);
        b.Make(100, Pf + @"Alpha\alpha.exe"); b.Make(200, Pf + @"Beta\beta.exe");
        b.Entry("{2}", "Beta Tool", "", $"\"{Pf}Beta\\unins000.exe\""); b.Entry("{1}", "Alpha Tool", "", $"\"{Pf}Alpha\\unins000.exe\"");
        b.Add(ItemKind.Service, "BetaSvc", Pf + @"Beta\beta.exe -s"); b.Add(ItemKind.Registry, @"HKLM\Software\Alpha"); b.Add(ItemKind.Registry, @"HKLM\Software\Mystery");
        b.E.Stopped(100, b.At(3)); b.E.Tick(b.At(13)); b.E.Stopped(200, b.At(20)); b.E.Tick(b.At(30));
        Assert.Equal(new HashSet<string> { "{1}", "Alpha", "alpha.exe" }, b.Of("Alpha Tool").Select(i => WinPath.Name(i.Path)).ToHashSet());
        Assert.Equal(Origin.Setup, b.One("BetaSvc")!.Origin); Assert.Contains(b.Of("Beta Tool"), i => i.Path == "BetaSvc");
        Assert.Equal(Origin.Unsure, b.One("Mystery")!.Origin);
    }
    [Fact] public void A_bundled_runtime_gets_its_own_entry_and_never_the_name()
    {
        b.E.Started(100, 1, Bench.Dl + "game-setup.exe", b.T);
        b.Make(100, @"D:\Fun\Game\g.exe"); b.Make(100, @"D:\Fun\Game\g.dll"); b.Make(100, @"C:\ProgramData\Package Cache\{v}\VC_redist.x64.exe");
        b.Entry("{v}", "Microsoft Visual C++ 2022 Redistributable (x64)", "", "\"C:\\ProgramData\\Package Cache\\{v}\\VC_redist.x64.exe\" /uninstall"); b.Entry("Game", "The Game", @"D:\Fun\Game", "u.exe");
        b.E.Stopped(100, b.At(3)); b.E.Tick(b.At(20));
        Assert.Equal((2 + 1, Bench.Key("Game")), (b.Of("The Game").Count, b.Named("The Game").UninstallKey));
        Assert.Equal(2, b.Store.Programs().Count);
    }
    [Fact] public void A_game_without_uninstaller_is_not_called_after_its_runtime()
    {
        b.E.Started(100, 1, Bench.Dl + "game-setup.exe", b.T); b.Pc.Product[Bench.Dl + "game-setup.exe"] = "The Game Setup";
        b.Make(100, @"D:\Fun\Game\g.exe"); b.Entry("{v}", "Microsoft Visual C++ 2022 Redistributable (x64)");
        b.E.Stopped(100, b.At(3)); b.E.Tick(b.At(20));
        Assert.Equal("", b.Named("The Game").UninstallKey);
    }

    [Fact] public void A_second_setup_of_the_same_program_is_an_update()
    {
        b.Install("App", Pf + "App", 0, Pf + @"App\a.exe"); var id = b.Named("App").Id;
        b.E.Started(300, 1, Bench.Dl + "app-2-setup.exe", b.At(60)); b.Make(300, Pf + @"App\new.dll", 61); b.E.Stopped(300, b.At(62)); b.E.Tick(b.At(80));
        Assert.Equal(id, b.Store.Programs().Single().Id); Assert.Equal(3, b.Of("App").Count);
    }
    [Fact] public void An_msi_upgrade_with_a_new_key_is_an_update()
    {
        b.E.Started(100, 1, @"C:\Windows\System32\msiexec.exe", b.T); b.Make(100, Pf + @"Pandoc\pandoc.exe"); b.Entry("{1}", "Pandoc 3.1.2"); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20));
        b.Pc.Entries.Clear(); b.Pc.Things.Clear();
        b.E.Started(101, 1, @"C:\Windows\System32\msiexec.exe", b.At(60)); b.Make(101, Pf + @"Pandoc\pandoc.exe", 61); b.Entry("{2}", "Pandoc 3.2.0"); b.E.Stopped(101, b.At(62)); b.E.Tick(b.At(80));
        var p = b.Store.Programs().Single(); Assert.Equal((Bench.Key("{2}"), "Pandoc 3.2.0"), (p.UninstallKey, p.Name));
    }
    [Fact] public void Two_editions_side_by_side_are_two_programs() { b.Install("Office 2019", Pf + "Office19", 0, Pf + @"Office19\a.exe"); b.Install("Office 2021", Pf + "Office21", 60, Pf + @"Office21\a.exe"); Assert.Equal(2, b.Store.Programs().Count); }
    [Fact] public void Updating_a_program_from_before_footprint_says_the_list_has_holes()
    {
        b.Pc.Entries.Add(new(Bench.Key("Old"), "Older App", Pf + "Older", "")); b.E.Started(100, 1, Bench.Dl + "older-setup.exe", b.T); b.Make(100, Pf + @"Older\n.dll"); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20));
        Assert.False(b.Named("Older App").Complete);
    }

    [Fact] public void Keys_made_before_the_install_are_not_its_own()
    {
        b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T); b.Make(100, Pf + @"Zephyr\a.exe"); b.Add(ItemKind.Registry, @"HKLM\Software\Zephyr", at: -900);
        b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20));
        Assert.DoesNotContain(b.Store.Items(b.Store.Programs().Single().Id), i => i.Kind == ItemKind.Registry && i.Origin == Origin.Setup);
    }
    [Fact] public void A_key_that_mentions_nothing_of_the_install_is_only_a_guess()
    {
        b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T); b.Make(100, Pf + @"App\a.exe"); b.Add(ItemKind.Registry, @"HKLM\Software\Spooler9"); b.Add(ItemKind.Registry, @"HKLM\Software\Classes\CLSID\{1}", $"InprocServer32={Pf}App\\a.dll");
        b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20));
        Assert.Equal(Origin.Unsure, b.One("Spooler9")!.Origin); Assert.Equal(Origin.Setup, b.One("CLSID")!.Origin);
    }

    [Fact] public void What_a_program_adds_on_its_first_run_is_recorded_and_alerted()
    {
        var id = b.Install("Zephyr", Pf + "Zephyr", 0, Pf + @"Zephyr\a.exe").Id; const string run = @"HKU\S-1-5-21-1\Software\Microsoft\Windows\CurrentVersion\Run\Zed";
        b.Add(ItemKind.Startup, run, $"\"{Pf}Zephyr\\a.exe\" --tray"); b.Add(ItemKind.Registry, @"HKU\S-1-5-21-1\Software\Zephyr"); b.Add(ItemKind.Registry, @"HKU\S-1-5-21-1\Software\Whoever");
        b.E.Background(b.At(100));
        Assert.Equal([Origin.Program, Origin.Program], b.Store.Items(id).Where(i => i.Path.StartsWith("HKU")).Select(i => i.Origin));
        Assert.Equal((id, run), (b.Store.Alerts().Single().Program!.Value, b.Store.Alerts().Single().Path)); Assert.Null(b.One("Whoever"));
    }
    [Fact] public void An_unknown_program_that_starts_by_itself_is_alerted_but_windows_is_not()
    {
        b.Add(ItemKind.Task, @"\Sneaky", @"C:\Users\E\AppData\Roaming\x\sneaky.exe"); b.Add(ItemKind.Task, @"\Microsoft\Windows\Foo", @"%windir%\foo.exe"); b.Add(ItemKind.Service, "WinThing", @"C:\Windows\System32\svchost.exe -k x");
        b.E.Background(b.At(1)); Assert.Equal((null, "sneaky.exe"), (b.Store.Alerts().Single().Program, b.Store.Alerts().Single().Who));
    }
    [Fact] public void An_install_that_adds_a_service_is_alerted() { b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T); b.Make(100, Pf + @"App\a.exe"); b.Add(ItemKind.Service, "ASvc", Pf + @"App\a.exe"); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20)); Assert.Equal("ASvc", b.Store.Alerts().Single().Path); }
    [Fact] public void Running_something_that_installs_nothing_adds_no_program() { b.E.Started(100, 1, Bench.Dl + "tool.exe", b.T); b.Add(ItemKind.Registry, @"HKLM\Software\Noise"); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20)); Assert.Empty(b.Store.Programs()); }
    [Fact] public void Old_records_are_never_updated() { b.Store.Save(new() { Name = "App", Folder = Pf + "App", UninstallKey = Bench.Key("App"), Old = true }); b.E.Started(100, 1, Bench.Dl + "a-setup.exe", b.T); b.Make(100, Pf + @"App\a.exe"); b.Entry("App", "App", Pf + "App"); b.E.Stopped(100, b.At(2)); b.E.Tick(b.At(20)); Assert.Equal(2, b.Store.Programs().Count); }
}
