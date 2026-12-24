using Footprint.Core;
using Xunit;

/// Cases where a careless tracker blames an install for things that are not its own, or loses what is.
public class OwnershipTests
{
    sealed class B : Bench;
    readonly B b = new();
    const string Pf = @"C:\Program Files\", Msi = @"C:\Windows\System32\msiexec.exe";
    void Done(int pid = 100, double s = 3) { b.E.Stopped(pid, b.At(s)); b.E.Tick(b.At(s + 17)); }
    void Setup(string name, int pid = 100, double s = 0) => b.E.Started(pid, 1, Bench.Dl + name, b.At(s));

    // ---- files

    [Fact] public void A_file_the_setup_made_is_its_own_whatever_date_the_setup_gave_it()
    {
        b.Pc.Made[Pf + @"App\a.xml"] = b.T.AddYears(-1); Setup("app-setup.exe"); b.Make(100, Pf + @"App\a.xml"); Done();
        Assert.Equal((Origin.Setup, false), (b.One("a.xml")!.Origin, b.One("a.xml")!.Before));
    }
    [Fact] public void A_file_deleted_and_made_again_by_a_setup_is_only_a_guess()
    {
        const string f = Pf + @"App\my.ini"; Setup("app-setup.exe"); b.Make(100, Pf + @"App\a.exe"); b.E.Deleted(f); b.Make(100, f); Done();
        Assert.Equal(Origin.Unsure, b.One("my.ini")!.Origin);
    }
    [Fact] public void What_a_downloaded_program_saves_elsewhere_is_not_recorded()
    {
        Setup("yt-dlp.exe"); b.Make(100, @"D:\Family\Trip\v1.mp4"); b.Make(100, @"D:\Novel\ch1.docx"); b.Make(100, @"C:\Users\E\AppData\Roaming\yt-dlp\s.ini"); Done();
        Assert.Null(b.One(".mp4")); Assert.Null(b.One(".docx")); Assert.NotNull(b.One("s.ini"));
    }
    [Fact] public void An_unpacked_program_without_uninstaller_outside_the_usual_places_is_only_a_guess()
    {
        Setup("tool.exe"); b.Make(100, @"D:\Stuff\Tool\t.exe"); b.Make(100, @"D:\Stuff\Tool\readme.txt"); Done();
        Assert.Equal((Origin.Unsure, Origin.Unsure), (b.One("t.exe")!.Origin, b.One("readme.txt")!.Origin));
    }
    [Fact] public void An_installed_program_outside_the_usual_places_owns_its_folder_and_nothing_else()
    {
        Setup("game-setup.exe"); b.Make(100, @"D:\Fun\Game\g.exe"); b.Make(100, @"D:\Family\x.jpg"); b.Make(100, @"C:\Users\E\Desktop\Game.lnk"); b.Entry("Game", "Game", @"D:\Fun\Game"); Done();
        Assert.Equal(Origin.Setup, b.One("g.exe")!.Origin); Assert.Equal(Origin.Setup, b.One("Game.lnk")!.Origin); Assert.Null(b.One("x.jpg"));
    }
    [Fact] public void Old_files_in_a_folder_a_setup_moved_were_there_before()
    {
        const string d = @"C:\Users\E\AppData\Roaming\NewMail"; b.Pc.Folders.Add(d); b.Pc.Files.Add(d + @"\mail.db"); b.Pc.Made[d + @"\mail.db"] = b.T.AddYears(-2);
        Setup("newmail-setup.exe"); b.Make(100, Pf + @"NewMail\m.exe"); b.E.Renamed(100, d, b.At(2)); Done();
        Assert.True(b.One("mail.db")!.Before);
    }
    [Fact] public void Files_the_setup_unpacked_and_then_moved_as_a_folder_are_its_own()
    {
        const string tmp = @"C:\Users\E\AppData\Local\Temp\x\new"; b.Pc.Made[tmp + @"\bin\a.dll"] = b.Pc.Made[Pf + @"App\bin\a.dll"] = b.T.AddYears(-1);
        Setup("app-setup.exe"); b.Make(100, tmp + @"\bin\a.dll"); b.Pc.Files.Remove(tmp + @"\bin\a.dll"); b.Pc.Files.Add(Pf + @"App\bin\a.dll"); b.Pc.Folders.Add(Pf + "App"); b.E.Renamed(100, Pf + "App", b.At(2)); Done();
        Assert.Equal((Origin.Setup, false), (b.One("a.dll")!.Origin, b.One("a.dll")!.Before));
    }
    [Fact] public void What_the_new_program_writes_before_its_setup_ends_is_kept_for_it()
    {
        Setup("chat-setup.exe"); b.Make(100, Pf + @"Chat\chat.exe"); b.E.Started(101, 100, Pf + @"Chat\chat.exe", b.At(2)); b.Make(101, @"C:\Users\E\AppData\Roaming\Chat\set.json", 3);
        b.E.Tick(b.At(10)); b.E.Stopped(100, b.At(12)); b.E.Tick(b.At(30)); b.E.Tick(b.At(31));
        Assert.Equal(Origin.Program, b.One("set.json")!.Origin);
    }

    // ---- the Windows Installer service

    [Fact] public void Files_from_the_service_are_a_guess_when_no_open_install_uses_it()
    {
        Setup("alpha-setup.exe"); b.Make(100, Pf + @"Alpha\a.exe"); b.E.Started(103, 2, Msi, b.At(1)); b.Make(103, Pf + @"Other\o.exe", 2); b.Make(103, Pf + @"Alpha\b.dll", 2); Done();
        Assert.Equal((Origin.Unsure, Origin.Setup), (b.One("o.exe")!.Origin, b.One("b.dll")!.Origin));
    }
    [Fact] public void A_setup_that_leaves_all_the_work_to_the_service_still_owns_its_folder()
    {
        Setup("alpha-setup.exe"); b.E.Started(103, 2, Msi, b.At(1)); b.Make(103, Pf + @"Alpha\a.exe", 2); b.Entry("{a}", "Alpha 1.0", "", "MsiExec.exe /X{a}"); Done();
        Assert.Equal(Origin.Setup, b.One("a.exe")!.Origin);
    }
    [Fact] public void An_msi_whose_entry_has_another_name_than_its_folder_still_gets_it()
    {
        b.E.Started(100, 1, Msi, b.T); b.Make(100, Pf + @"Qwerty\q.exe"); b.Entry("{a}", "Contoso Suite", "", "MsiExec.exe /X{a}"); Done();
        Assert.Equal(Bench.Key("{a}"), b.Named("Contoso Suite").UninstallKey);
    }

    // ---- uninstall entries and folders

    [Fact] public void An_entry_that_has_nothing_to_do_with_the_install_is_not_its_uninstaller()
    {
        Setup("tool.exe"); b.Make(100, @"C:\Users\E\AppData\Roaming\Tool\s.ini"); b.Entry("Zoom", "Zoom Workplace", Pf + "Zoom", "u.exe"); Done();
        Assert.Equal("", b.Store.Programs().Single().UninstallKey); Assert.NotEqual(Origin.Setup, b.One(@"\Zoom")?.Origin);
    }
    [Fact] public void An_update_that_touches_one_folder_does_not_shrink_the_program()
    {
        b.Install("Game", @"D:\Fun\Game", 0, @"D:\Fun\Game\g.exe", @"D:\Fun\Game\lang\a.txt"); Setup("game-patch-setup.exe", 300, 60); b.Make(300, @"D:\Fun\Game\lang\b.txt", 61); Done(300, 62);
        Assert.Equal(@"D:\Fun\Game", b.Named("Game").Folder); Assert.Equal(Origin.Setup, b.One("b.txt")!.Origin);
    }
    [Theory] [InlineData(@"C:\ProgramData\Package Cache\{g}\setup.exe")] [InlineData(@"C:\Program Files (x86)\InstallShield Installation Information\{g}\setup.exe")]
    public void The_folder_where_a_setup_keeps_itself_is_not_the_program(string kept)
    {
        Setup("thing-setup.exe"); b.Make(100, @"D:\Apps\Thing\t.exe"); b.Make(100, kept); b.Entry("{g}", "Thing 1.0", "", $"\"{kept}\" -remove"); Done();
        Assert.Equal(@"D:\Apps\Thing", b.Named("Thing 1.0").Folder); Assert.Equal(Origin.Setup, b.One("t.exe")!.Origin);
    }
    [Fact] public void An_update_in_a_shared_folder_goes_to_the_program_it_names()
    {
        b.Install("PhotoApp", Pf + "Vendor", 0, Pf + @"Vendor\p.exe"); b.Install("VideoApp", Pf + "Vendor", 60, Pf + @"Vendor\v.exe");
        Setup("VideoApp-2-setup.exe", 400, 200); b.Make(400, Pf + @"Vendor\v2.dll", 201); Done(400, 202);
        Assert.Contains(b.Of("VideoApp"), i => i.Path.EndsWith("v2.dll")); Assert.DoesNotContain(b.Of("PhotoApp"), i => i.Path.EndsWith("v2.dll"));
    }
    [Fact] public void An_update_in_a_shared_folder_that_names_nobody_is_a_guess()
    {
        b.Install("PhotoApp", Pf + "Vendor", 0, Pf + @"Vendor\p.exe"); b.Install("VideoApp", Pf + "Vendor", 60, Pf + @"Vendor\v.exe");
        Setup("patch.exe", 400, 200); b.Make(400, Pf + @"Vendor\x.dll", 201); Done(400, 202);
        Assert.Equal(Origin.Unsure, b.One("x.dll")!.Origin);
    }
    [Fact] public void What_a_program_writes_in_a_shared_folder_is_its_own()
    {
        b.Install("PhotoApp", Pf + "Vendor", 0, Pf + @"Vendor\p.exe"); b.Install("VideoApp", Pf + "Vendor", 60, Pf + @"Vendor\v.exe");
        b.E.Started(5, 1, Pf + @"Vendor\v.exe", b.At(200)); b.Make(5, Pf + @"Vendor\v.log", 201); b.E.Tick(b.At(210));
        Assert.Contains(b.Of("VideoApp"), i => i.Path.EndsWith("v.log") && i.Origin == Origin.Program);
    }
    [Fact] public void A_runtime_installed_alone_is_one_program()
    {
        const string n = "Microsoft Visual C++ 2022 Redistributable (x64)", f = @"C:\ProgramData\Package Cache\{v}\VC_redist.x64.exe";
        Setup("VC_redist.x64.exe"); b.Pc.Product[Bench.Dl + "VC_redist.x64.exe"] = n; b.Make(100, f); b.Entry("{v}", n, "", $"\"{f}\" /uninstall"); Done();
        Assert.Equal(Bench.Key("{v}"), b.Store.Programs().Single().UninstallKey);
    }

    // ---- registry, startup

    [Fact] public void A_key_of_the_maker_or_with_one_common_word_is_not_proof()
    {
        Setup("GoogleDriveSetup.exe"); b.Make(100, Pf + @"Google\Drive File Stream\d.exe"); b.Entry("{d}", "Google Drive", Pf + @"Google\Drive File Stream");
        b.Add(ItemKind.Registry, @"HKU\S-1-5-21-1\Software\Google\Chrome\PreferenceMACs"); Done();
        b.Add(ItemKind.Registry, @"HKU\S-1-5-21-1\Software\Drive.NET"); b.E.Background(b.At(2000));
        Assert.NotEqual(Origin.Setup, b.One("PreferenceMACs")?.Origin); Assert.Null(b.One("Drive.NET"));
    }
    [Theory] [InlineData(@"HKLM\Software\Node.js", true)] [InlineData(@"HKLM\Software\Classes\NodeJS.File", true)] [InlineData(@"HKLM\Software\NodeJS Tools", false)]
    public void Keys_named_after_the_program_are_its_own(string key, bool own)
    {
        Setup("node-v20.1.0-x64.exe"); b.Make(100, Pf + @"nodejs\n.exe"); b.Add(ItemKind.Registry, key); Done();
        Assert.Equal(own ? Origin.Setup : Origin.Unsure, b.One(key)!.Origin);
    }
    [Fact] public void A_startup_entry_that_does_not_mention_the_install_is_not_blamed_on_it()
    {
        Setup("alpha-setup.exe"); b.Make(100, Pf + @"Alpha\a.exe"); b.Add(ItemKind.Startup, @"HKU\S-1-5-21-1\Software\Microsoft\Windows\CurrentVersion\Run\Zed", @"C:\Zed\zed.exe"); Done();
        Assert.Equal((null, "zed.exe"), (b.Store.Alerts().Single().Program, b.Store.Alerts().Single().Who));
    }
    [Fact] public void A_task_made_without_quotes_still_tells_its_program()
    {
        var text = Rules.TaskText("<Task><Actions><Exec><Command>C:\\Program</Command><Arguments>Files\\A &amp; B\\demo.exe -x</Arguments></Exec></Actions></Task>");
        Assert.Contains(@"C:\Program Files\A & B\demo.exe -x", text); Assert.Equal("nonsense", Rules.TaskText("nonsense"));
    }

    // ---- when something goes wrong

    [Fact] public void A_setup_that_opens_its_readme_is_done_all_the_same()
    {
        Setup("a-setup.exe"); b.Make(100, Pf + @"Alpha\a.exe"); b.E.Started(101, 100, @"C:\Windows\System32\notepad.exe", b.At(2)); Done();
        Assert.Single(b.Store.Programs());
    }
    [Fact] public void An_install_that_could_not_be_saved_is_tried_again()
    {
        Setup("alpha-setup.exe"); b.Make(100, Pf + @"Alpha\a.exe"); b.Add(ItemKind.Registry, @"HKLM\Software\Alpha"); var e = b.Pc.Entries; b.Pc.Entries = null!; b.E.Stopped(100, b.At(2));
        b.E.Tick(b.At(20)); Assert.True(b.E.Busy); b.Pc.Entries = e; b.E.Tick(b.At(40));
        Assert.Equal(2, b.Store.Items(b.Store.Programs().Single().Id).Count(i => i.Origin == Origin.Setup)); Assert.False(b.E.Busy);
    }
    [Fact] public void An_install_that_can_never_be_saved_is_given_up_and_reported()
    {
        Setup("alpha-setup.exe"); b.Make(100, Pf + @"Alpha\a.exe"); b.Pc.Entries = null!; b.E.Stopped(100, b.At(2));
        for (var s = 20; s < 200; s += 10) b.E.Tick(b.At(s));
        Assert.False(b.E.Busy); Assert.Contains(b.Store.History(), h => h.What.Contains("could not be recorded"));
    }
    [Fact] public void Lost_events_are_in_the_history() { b.E.EventsLost(b.T); Assert.Single(b.Store.History()); }
}
