using Footprint.Core;
using Xunit;

public class RulesTests
{
    static readonly DateTime t = new(2026, 12, 22, 12, 0, 0, DateTimeKind.Utc);
    static readonly TrackedProgram app = new() { Id = 1, Name = "App", Folder = @"D:\Games\App" };
    static string? L(string path, ItemKind k = ItemKind.File, Origin o = Origin.Setup, bool shared = false, bool before = false) => Rules.Lock(new(k, path, o, "", t, before), app, shared);

    [Theory]
    [InlineData(@"C:\Windows\System32\msvcp140.dll")] [InlineData(@"C:\Users\E\Documents\book.docx")] [InlineData(@"C:\Users\E\Novel\ch1.txt")]
    [InlineData(@"C:\Users\E\OneDrive - Personal\a.txt")] [InlineData(@"C:\Users\E\Desktop\notes.txt")] [InlineData(@"C:\Users\Public\Pictures\a.jpg")] [InlineData(@"D:\Family\letter.docx")]
    [InlineData(@"C:\Users\E\AppData\Roaming\StardewValley\Saves\me")] [InlineData(@"C:\Games\WoW\_retail_\WTF\Config.wtf")] [InlineData(@"C:\Program Files (x86)\Steam\userdata\1\remote\a")]
    [InlineData(@"C:\Users\E\AppData\LocalLow\Team Cherry\Hollow Knight\user1.dat")] [InlineData(@"D:\Games\App\slot1.sav")]
    [InlineData(@"C:\Program Files\Common Files\x.dll")] [InlineData(@"C:\ProgramData\Package Cache\{1}\vc_redist.x64.exe")] [InlineData(@"C:\Program Files\dotnet\shared\x.dll")]
    [InlineData(@"C:\Program Files (x86)\Microsoft\EdgeWebView\a.dll")] [InlineData(@"C:\Program Files (x86)\Microsoft\EdgeUpdate\a.exe")]
    [InlineData(@"C:\Program Files\App\..\..\Windows\x")] [InlineData(@"C:\")] [InlineData(@"\\server\share\x")]
    public void Locked_files(string p) => Assert.NotNull(L(p));

    [Theory]
    [InlineData(@"C:\Program Files\App\a.dll")] [InlineData(@"C:\Users\E\AppData\Roaming\vlc\a.ini")] [InlineData(@"C:\ProgramData\App\a.txt")] [InlineData(@"D:\Games\App\bin\a.exe")]
    [InlineData(@"C:\Users\Public\Desktop\App.lnk")] [InlineData(@"C:\Users\E\Desktop\App.lnk")] [InlineData(@"C:\ProgramData\Microsoft\Windows\Start Menu\Programs\App.lnk")]
    public void Free_files(string p) => Assert.Null(L(p));

    [Fact] public void Shortcut_on_the_desktop_is_only_free_when_a_setup_made_it() => Assert.NotNull(L(@"C:\Users\E\Desktop\App.lnk", o: Origin.You));
    [Fact] public void Shared_or_older_things_are_locked() { Assert.NotNull(L(@"C:\Program Files\App\a.dll", shared: true)); Assert.NotNull(L(@"C:\Program Files\App\a.dll", before: true)); }
    [Fact] public void A_generic_program_folder_frees_nothing() => Assert.NotNull(Rules.Lock(new(ItemKind.File, @"D:\Games\Other\a.exe", Origin.Setup, "", t), new() { Folder = @"D:\Games" }, false));

    [Theory]
    [InlineData(ItemKind.Service, "DemoSvc")] [InlineData(ItemKind.Task, @"\DemoTask")] [InlineData(ItemKind.Startup, @"HKU\S-1-5-21-1\Software\Microsoft\Windows\CurrentVersion\Run\Demo")] [InlineData(ItemKind.Registry, @"HKLM\Software\Demo")]
    public void Unsure_system_things_are_locked_and_proven_ones_are_free(ItemKind k, string p) { Assert.NotNull(L(p, k, Origin.Unsure)); Assert.Null(L(p, k)); }
    [Fact] public void Unsure_files_can_still_be_ticked() => Assert.Null(L(@"C:\Program Files\App\a.dll", o: Origin.Unsure));
    [Fact] public void Everything_of_the_old_version_is_locked() => Assert.NotNull(Rules.Lock(new(ItemKind.File, @"C:\Program Files\App\a.dll", Origin.Unsure, "", t), new() { Old = true, Folder = @"C:\Program Files\App" }, false));
    [Theory] [InlineData("edgeupdate")] [InlineData("edgeupdatem")] [InlineData("GoogleUpdaterService1.2")]
    public void Update_services_shared_by_programs_are_locked(string s) => Assert.NotNull(L(s, ItemKind.Service));

    [Theory]
    [InlineData(@"HKLM\Software", false)] [InlineData(@"HKLM\Software\Microsoft", false)] [InlineData(@"HKLM\Software\Microsoft\Windows", false)] [InlineData(@"HKLM\Software\WOW6432Node", false)]
    [InlineData(@"HKLM\Software\Classes", false)] [InlineData(@"HKLM\Software\Classes\CLSID", false)] [InlineData(@"HKLM\Software\Classes\WOW6432Node\CLSID", false)] [InlineData(@"HKLM\System\Select", false)]
    [InlineData(@"HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall", false)] [InlineData(@"HKU\S-1-5-21-1\Software", false)] [InlineData(@"HKU", false)] [InlineData(@"HKLM\Software\Classes\*\shell", false)]
    [InlineData(@"HKLM\Software\VideoLAN", true)] [InlineData(@"HKLM\Software\WOW6432Node\PrintJet", true)] [InlineData(@"HKU\S-1-5-21-1\Software\7-Zip", true)]
    [InlineData(@"HKLM\Software\Classes\CLSID\{1}", true)] [InlineData(@"HKLM\Software\Classes\*\shell\VLC", true)] [InlineData(@"HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall\VLC", true)]
    public void Registry(string k, bool ok) => Assert.Equal(ok, Rules.SafeRegistry(k));

    const string dl = @"C:\Users\E\Downloads\App-setup.exe";
    [Theory]
    [InlineData(@"C:\Program Files\Google\Chrome\Application\chrome.exe", false, false)] [InlineData(@"C:\Windows\explorer.exe", false, false)] [InlineData(@"C:\Program Files\App\app.exe", true, false)]
    [InlineData(@"C:\Windows\System32\msiexec.exe", false, true)] [InlineData(@"C:\Windows\System32\cmd.exe", false, true)] [InlineData(@"C:\Users\E\AppData\Local\Temp\is-1\App.tmp", false, true)]
    [InlineData(@"C:\Game\_CommonRedist\vc_redist.x64.exe", true, true)] [InlineData(@"C:\Users\E\AppData\Local\SquirrelTemp\Update.exe", true, true)] [InlineData(@"C:\Users\E\Downloads\redist\dx.exe", false, true)]
    public void Which_children_work_for_a_setup(string exe, bool made, bool joins) => Assert.Equal(joins, Rules.Joins(exe, dl, made));

    [Theory]
    [InlineData(@"C:\Program Files", true)] [InlineData(@"C:\Program Files (x86)\", true)] [InlineData(@"D:\", true)] [InlineData(@"D:\Games", true)] [InlineData(@"C:\Users\E\AppData\Local\Programs", true)]
    [InlineData(@"C:\Users\E\Documents", true)] [InlineData(@"C:\Users\E", true)] [InlineData(@"C:\ProgramData", true)] [InlineData(@"C:\Windows\System32", true)] [InlineData("", true)]
    [InlineData(@"D:\Games\App", false)] [InlineData(@"C:\Program Files\App", false)] [InlineData(@"C:\Users\E\AppData\Local\Programs\App", false)] [InlineData(@"C:\Users\E\AppData\Roaming\App", false)]
    public void Generic_folders(string f, bool g) => Assert.Equal(g, Rules.Generic(f));

    [Theory]
    [InlineData("7-Zip 24.08 (x64)", "7-Zip 25.01 (x64)", true)] [InlineData("Pandoc 3.1.2", "Pandoc 3.2", true)] [InlineData("Office 2019", "Office 2021", false)] [InlineData("App", "App Tools", false)]
    public void Names_without_version(string a, string b, bool same) => Assert.Equal(same, Rules.PlainName(a) == Rules.PlainName(b));

    [Theory]
    [InlineData("Microsoft Visual C++ 2022 X64 Minimum Runtime", true)] [InlineData("Microsoft Windows Desktop Runtime - 8.0.1 (x64)", true)] [InlineData("Microsoft Edge WebView2 Runtime", true)] [InlineData("NVIDIA PhysX", true)] [InlineData("Notepad++ (64-bit x64)", false)]
    public void Runtimes(string n, bool r) => Assert.Equal(r, Rules.IsRuntime(n));

    [Theory]
    [InlineData("127.0.0.1", true)] [InlineData("192.168.1.9", true)] [InlineData("10.2.3.4", true)] [InlineData("172.20.1.1", true)] [InlineData("fe80::1", true)] [InlineData("::1", true)] [InlineData("::ffff:192.168.0.2", true)] [InlineData("239.255.255.250", true)]
    [InlineData("8.8.8.8", false)] [InlineData("172.40.1.1", false)] [InlineData("2607:f8b0::1", false)]
    public void Home_network_is_not_the_internet(string ip, bool local) => Assert.Equal(local, Rules.LocalAddress(System.Net.IPAddress.Parse(ip)));
    [Fact] public void Address_as_a_number_the_way_windows_gives_it() { Assert.True(Rules.LocalAddress(0x0901A8C0)); Assert.False(Rules.LocalAddress(0x08080808)); Assert.False(Rules.LocalAddress(null)); }

    [Theory]
    [InlineData("\"C:\\a b\\u.exe\" /S", @"C:\a b\u.exe", "/S")] [InlineData(@"C:\a b\u.exe /S", @"C:\a b\u.exe", "/S")] [InlineData(@"MsiExec.exe /I{12}", "MsiExec.exe", "/X{12}")] [InlineData("rundll32.exe x.dll,Go", "rundll32.exe", "x.dll,Go")]
    public void Uninstall_command_is_split(string cmd, string exe, string args) => Assert.Equal((exe, args), Rules.SplitCommand(cmd, x => x == @"C:\a b\u.exe"));

    [Theory]
    [InlineData(@"C:\Users\E\Downloads\vlc-win64.exe", true)] [InlineData(@"C:\Users\E\Downloads\uninstall.exe", false)] [InlineData(@"C:\Windows\System32\msiexec.exe", true)] [InlineData(@"C:\Windows\System32\notepad.exe", false)]
    [InlineData(@"D:\stuff\Game_Setup.exe", true)] [InlineData(@"C:\ProgramData\Footprint\Run\vlc-win64.exe", true)] [InlineData(@"C:\Program Files\X\x.exe", false)]
    public void What_is_a_setup(string exe, bool yes) => Assert.Equal(yes, Rules.IsInstaller(exe));

    [Theory]
    [InlineData(@"C:\Users\E\AppData\Roaming\App\s.json", true)] [InlineData(@"D:\Games\App\log.txt", true)] [InlineData(@"C:\ProgramData\App\x", true)] [InlineData(@"D:\Family\letter.docx", false)] [InlineData(@"C:\Users\E\Documents\a.docx", false)]
    public void Where_a_program_keeps_its_own_files(string p, bool yes) => Assert.Equal(yes, Rules.AppPlace(p, app.Folder));

    [Fact] public void Windows_own_churn_is_noise() => Assert.True(Rules.IsNoise(@"C:\Users\E\AppData\Local\Microsoft\Windows\PowerShell\StartupProfileData-NonInteractive"));
    [Fact] public void Toc_title_without_colours() => Assert.Equal("Details! Damage Meter", Nested.TocTitle("\uFEFF## Interface: 1\r\n## Title: |cffff8800Details!|r Damage Meter\r\n"));
}
