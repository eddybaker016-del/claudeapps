using Footprint.Core;
using Xunit;

class FakePc : ISystemProbe, ISystemItems
{
    public HashSet<string> Files = new(StringComparer.OrdinalIgnoreCase);
    public Dictionary<string, string> Text = new(StringComparer.OrdinalIgnoreCase);
    public Dictionary<string, DateTime> Made = new(StringComparer.OrdinalIgnoreCase);
    public List<(ItemKind, string)> New = [];
    public List<UninstallEntry> Entries = [];
    public HashSet<string> Sys = [];
    public bool FileExists(string p) => Files.Contains(p);
    public DateTime? CreatedUtc(string p) => Made.TryGetValue(p, out var d) ? d : null;
    public string? ReadText(string p) => Text.GetValueOrDefault(p);
    public IReadOnlyList<(ItemKind Kind, string Path)> NewSince() => New;
    public void Rebase() => New = [];
    public IReadOnlyList<UninstallEntry> UninstallEntries() => Entries;
    public string? ProductName(string exe) => null;
    public string? KeepInstaller(string exe, int pid) => @"D:\Installers\" + WinPath.Name(exe);
    public bool Exists(Item x) => Sys.Contains(x.Path);
    public string Export(Item x) => "saved";
    public void Delete(Item x) => Sys.Remove(x.Path);
    public void Restore(Item x, string saved) => Sys.Add(x.Path);
}

public class EngineTests
{
    readonly DateTime t = new(2026, 12, 22, 12, 0, 0, DateTimeKind.Utc);
    readonly FakePc pc = new();
    readonly Store store = new(":memory:");
    readonly Engine e;
    public EngineTests()
    {
        e = new(store, pc);
        e.Seed(1, 0, @"C:\Windows\explorer.exe");
        e.Seed(2, 0, @"C:\Windows\System32\services.exe");
    }
    void Make(int pid, string p, int s = 1) { pc.Files.Add(p); e.Created(pid, p, t.AddSeconds(s)); }

    TrackedProgram Install(string exe, string name, string folder, params string[] files)
    {
        e.Started(100, 1, exe, t);
        foreach (var f in files) Make(100, f);
        var key = @"HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall\" + name;
        pc.New = [(ItemKind.Registry, key)];
        pc.Entries.Add(new(key, name, folder, "x"));
        e.Stopped(100, t.AddSeconds(2));
        e.Tick(t.AddSeconds(30));
        return store.Programs().Single(p => p.Name == name);
    }

    [Fact]
    public void Install_records_files_dlls_registry_and_keeps_setup()
    {
        var p = Install(@"C:\Users\E\Downloads\vlc-win64.exe", "VLC", @"C:\Program Files\VideoLAN\VLC", @"C:\Program Files\VideoLAN\VLC\vlc.exe", @"C:\Program Files\VideoLAN\VLC\libvlc.dll", @"C:\Users\E\AppData\Local\Temp\x.tmp");
        var items = store.Items(p.Id);
        Assert.Equal(3, items.Count);
        Assert.Contains(items, i => i.Kind == ItemKind.Dll);
        Assert.Contains(items, i => i.Kind == ItemKind.Registry);
        Assert.Equal(@"D:\Installers\vlc-win64.exe", p.Installer);
        Assert.Equal("VLC", store.Find("libvlc").Single().Program.Name);
    }

    [Fact]
    public void Child_processes_and_windows_installer_service_count_as_the_same_install()
    {
        e.Started(100, 1, @"C:\Users\E\Downloads\Setup.exe", t);
        e.Started(101, 100, @"C:\Users\E\AppData\Local\Temp\is-1\Setup.tmp", t);
        e.Started(102, 2, @"C:\Windows\System32\msiexec.exe", t);
        Make(101, @"C:\Program Files\App\a.exe");
        Make(102, @"C:\Program Files\App\b.dll");
        foreach (var i in new[] { 100, 101, 102 }) e.Stopped(i, t.AddSeconds(3));
        e.Tick(t.AddSeconds(5));
        Assert.Empty(store.Programs());
        e.Tick(t.AddSeconds(12));
        Assert.Equal(2, store.Items(store.Programs().Single().Id).Count);
    }

    [Fact]
    public void Program_started_by_its_setup_does_not_keep_the_install_open()
    {
        e.Started(100, 1, @"C:\Users\E\Downloads\AppSetup.exe", t);
        Make(100, @"C:\Program Files\App\app.exe");
        e.Started(101, 100, @"C:\Program Files\App\app.exe", t.AddSeconds(2));
        e.Stopped(100, t.AddSeconds(3));
        e.Tick(t.AddSeconds(20));
        var p = store.Programs().Single();
        Make(101, @"C:\Users\E\AppData\Roaming\App\settings.json", 30);
        e.Tick(t.AddSeconds(40));
        Assert.Contains(store.Items(p.Id), i => i.Path.EndsWith("settings.json"));
    }

    [Fact]
    public void Second_setup_of_the_same_program_is_an_update()
    {
        Install(@"C:\Users\E\Downloads\a-setup.exe", "App", @"C:\Program Files\App", @"C:\Program Files\App\a.exe");
        e.Started(100, 1, @"C:\Users\E\Downloads\a-setup-2.exe", t);
        Make(100, @"C:\Program Files\App\new.dll");
        e.Stopped(100, t.AddSeconds(2));
        e.Tick(t.AddSeconds(30));
        Assert.Equal(3, store.Items(store.Programs().Single().Id).Count);
    }

    [Fact]
    public void Wow_addon_gets_its_toc_name_and_who_added_it()
    {
        const string wow = @"C:\Games\World of Warcraft", add = wow + @"\_classic_era_\Interface\AddOns\";
        Install(@"C:\Users\E\Downloads\wow-setup.exe", "World of Warcraft", wow, wow + @"\wow.exe");
        Install(@"C:\Users\E\Downloads\curse-setup.exe", "CurseForge", @"C:\Curse", @"C:\Curse\curse.exe");
        pc.Text[add + @"Details\Details.toc"] = "\uFEFF## Interface: 11508\r\n## Title: |cffff8800Details!|r Damage Meter\r\n";
        e.Started(200, 1, @"C:\Curse\curse.exe", t);
        Make(200, add + @"Details\core.lua"); Make(200, add + @"Details_Options\x.lua");
        Make(1, add + @"MyBars\MyBars.lua");
        e.Tick(t.AddSeconds(60));
        var kids = store.Children(store.Programs().Single(p => p.Name == "World of Warcraft").Id);
        Assert.Equal(["Details! Damage Meter", "MyBars"], kids.Select(k => k.Name));
        Assert.Equal(["CurseForge", "You"], kids.Select(k => k.AddedBy));
        Assert.Equal(2, store.Items(kids[0].Id).Count);
    }

    [Fact]
    public void Steam_games_workshop_and_mods_nest()
    {
        const string s = @"C:\Program Files (x86)\Steam";
        Install(@"C:\Users\E\Downloads\SteamSetup.exe", "Steam", s, s + @"\steam.exe");
        e.SteamManifests = _ => ["\"AppState\"\n{\n\"appid\" \"294100\"\n\"name\" \"RimWorld\"\n\"installdir\" \"RimWorldDir\"\n}"];
        e.Started(200, 1, s + @"\steam.exe", t);
        Make(200, s + @"\steamapps\common\RimWorldDir\game.exe");
        Make(200, s + @"\steamapps\workshop\content\294100\2009463077\About.xml");
        Make(1, s + @"\steamapps\common\RimWorldDir\Mods\Mine\a.xml");
        e.Tick(t.AddSeconds(60));
        var game = store.Children(store.Programs().Single(p => p.Name == "Steam").Id).Single();
        Assert.Equal(("RimWorld", "Steam"), (game.Name, game.AddedBy));
        Assert.Equal(2, store.Children(game.Id).Count);
        Assert.Contains(store.Children(game.Id), m => m is { Name: "Mine", AddedBy: "You" });
    }

    [Fact]
    public void File_that_was_there_before_is_marked_replaced()
    {
        pc.Files.Add(@"C:\App\shared.dll"); pc.Made[@"C:\App\shared.dll"] = t.AddDays(-9);
        e.Started(100, 1, @"C:\Users\E\Downloads\setup.exe", t);
        e.Renamed(100, @"C:\App\shared.dll", t);
        e.Stopped(100, t); e.Tick(t.AddSeconds(20));
        Assert.True(store.Items(store.Programs().Single().Id).Single().Replaced);
    }

    [Fact]
    public void Deleted_files_are_forgotten_and_empty_programs_disappear()
    {
        e.Started(100, 1, @"C:\Users\E\Downloads\setup.exe", t);
        Make(100, @"C:\Program Files\App\a.exe");
        e.Stopped(100, t); e.Tick(t.AddSeconds(20));
        pc.Files.Clear(); e.Deleted(@"C:\Program Files\App\a.exe"); e.Tick(t.AddSeconds(30));
        Assert.Empty(store.Programs());
    }

    [Fact]
    public void Vendor_key_used_by_another_program_is_kept()
    {
        var a = store.Save(new() { Name = "Chrome" }); var b = store.Save(new() { Name = "Drive" });
        store.Add(a.Id, [new(ItemKind.Registry, @"HKLM\Software\Google", "", t)]);
        store.Add(b.Id, [new(ItemKind.Registry, @"HKLM\Software\Google\Drive", "", t)]);
        pc.Sys = [@"HKLM\Software\Google", @"HKLM\Software\Google\Drive"];
        var r = new Remover(store, pc, Path.GetTempPath());
        Assert.NotNull(r.Plan(a.Id).Single().Keep);
        Assert.Null(r.Plan(b.Id).Single().Keep);
        Assert.Throws<InvalidOperationException>(() => r.Remove(a.Id, store.Items(a.Id)));
        var (dir, bad) = r.Remove(b.Id, store.Items(b.Id));
        Assert.Empty(bad); Assert.Single(pc.Sys); Assert.Null(store.Get(b.Id));
        Assert.Empty(r.Restore(dir)); Assert.Equal(2, pc.Sys.Count);
        Assert.Contains(store.Programs(), p => p.Name == "Drive");
        Directory.Delete(dir, true);
    }

    [Theory]
    [InlineData("\"C:\\a b\\u.exe\" /S", @"C:\a b\u.exe", "/S")]
    [InlineData(@"C:\a b\u.exe /S", @"C:\a b\u.exe", "/S")]
    [InlineData(@"MsiExec.exe /I{12}", "MsiExec.exe", "/X{12}")]
    public void Splits(string cmd, string exe, string args) => Assert.Equal((exe, args), Rules.SplitCommand(cmd, x => x == @"C:\a b\u.exe"));

    [Fact]
    public void Uninstaller_is_not_an_install() { e.Started(100, 1, @"C:\Users\E\Downloads\uninstall.exe", t); Assert.False(e.Busy); }
}

public class RuleTests
{
    [Fact] public void Windows_own_app_data_is_noise() => Assert.True(Rules.IsNoise(@"C:\Users\E\AppData\Local\Microsoft\Windows\PowerShell\StartupProfileData-NonInteractive"));
    static string? P(string path, ItemKind k = ItemKind.File, int owners = 1) => Rules.Protect(new(k, path, "", DateTime.UtcNow), owners);
    [Theory]
    [InlineData(@"C:\Windows\System32\msvcp140.dll")] [InlineData(@"C:\Users\E\Documents\book.docx")] [InlineData(@"C:\Users\E\AppData\Roaming\StardewValley\Saves\me")]
    [InlineData(@"C:\Games\WoW\_retail_\WTF\Config.wtf")] [InlineData(@"C:\Program Files\Common Files\x.dll")] [InlineData(@"C:\App\..\Windows\x")] [InlineData(@"C:\")]
    public void Kept(string p) => Assert.NotNull(P(p));
    [Theory]
    [InlineData(@"C:\Program Files\App\a.dll")] [InlineData(@"C:\Users\E\AppData\Roaming\vlc\a.ini")] [InlineData(@"C:\Windows\Temp\x\a.txt")]
    public void Deletable(string p) => Assert.Null(P(p));
    [Fact] public void Shared_is_kept() => Assert.NotNull(P(@"C:\Program Files\App\a.dll", owners: 2));
    [Theory]
    [InlineData(@"HKLM\Software", false)] [InlineData(@"HKLM\Software\Microsoft", false)] [InlineData(@"HKLM\Software\Microsoft\Windows", false)] [InlineData(@"HKLM\Software\WOW6432Node", false)]
    [InlineData(@"HKLM\Software\Classes", false)] [InlineData(@"HKLM\Software\Classes\CLSID", false)] [InlineData(@"HKLM\System\Select", false)] [InlineData(@"HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall", false)]
    [InlineData(@"HKLM\Software\VideoLAN", true)] [InlineData(@"HKLM\Software\WOW6432Node\PrintJet", true)] [InlineData(@"HKU\S-1-5-21-1\Software\7-Zip", true)] [InlineData(@"HKU\S-1-5-21-1\Software", false)]
    [InlineData(@"HKLM\Software\Classes\CLSID\{1}", true)] [InlineData(@"HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall\VLC", true)]
    public void Registry(string k, bool ok) => Assert.Equal(ok, Rules.SafeRegistry(k));
}
