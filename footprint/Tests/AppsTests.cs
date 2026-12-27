using System.Buffers.Binary;
using Footprint.Core;
namespace Footprint.Tests;

public class AppsTests
{
    static readonly DateTime at = new(2026, 12, 20, 8, 0, 0, DateTimeKind.Utc);

    [Fact]
    public void Reads_when_a_program_was_opened()
    {
        var b = new byte[72];
        BinaryPrimitives.WriteInt64LittleEndian(b.AsSpan(60), at.ToFileTimeUtc());
        Assert.Equal((@"C:\Program Files\VideoLAN\VLC\vlc.exe", at), LastUse.UserAssist("{6Q809377-6NS0-444O-8957-N3773S02200R}\\IvqrbYNA\\IYP\\iyp.rkr", b)); // rot13, with the number of Program Files
        Assert.Null(LastUse.UserAssist("HRZR_PGYFRFFVBA", b));
        Assert.Null(LastUse.UserAssist(@"P:\k.rkr", new byte[72])); // never opened
    }

    [Theory]
    [InlineData("VLC.EXE-1A2B3C4D.pf", "vlc.exe")]
    [InlineData("MY-APP.EXE-1A2B3C4D.pf", "my-app.exe")]
    [InlineData("layout.ini", null)]
    public void Reads_the_name_in_a_prefetch_file(string f, string? exe) => Assert.Equal(exe, LastUse.Prefetch(f));

    [Theory]
    [InlineData(@"""C:\Program Files\X\unins000.exe"" /SILENT", @"C:\Program Files\X\unins000.exe", "/SILENT")]
    [InlineData(@"C:\Program Files\X\un.exe /a b", @"C:\Program Files\X\un.exe", "/a b")]
    [InlineData(@"MsiExec.exe /I{ABC}", "MsiExec.exe", "/X{ABC}")] // I would open the repair window
    [InlineData(@"C:\X\un.exe", @"C:\X\un.exe", "")]
    public void Splits_the_uninstall_command(string cmd, string exe, string args) => Assert.Equal((exe, args), AppRules.Command(cmd));

    [Theory]
    [InlineData(@"""C:\Program Files (x86)\Steam\steam.exe"" steam://uninstall/1086940", "steam://uninstall/1086940")]
    [InlineData(@"C:\x.exe steam://run/1", null)]
    public void Steam_removes_its_own_games(string cmd, string? url) => Assert.Equal(url, AppRules.Steam(cmd));

    [Theory]
    [InlineData(@"C:\Program Files\VLC\", true)] [InlineData(@"D:\Games\Doom", true)]
    [InlineData(@"C:\", false)] [InlineData(@"C:\Program Files", false)] [InlineData(@"C:\Windows\System32", false)] [InlineData("", false)] [InlineData(@"C:\Users\You\AppData\Local", false)] [InlineData(@"C:\ProgramData", false)] [InlineData(@"C:\Users\You", false)]
    public void Only_a_folder_of_its_own_counts(string folder, bool own) => Assert.Equal(own, AppRules.OwnFolder(folder));

    [Theory]
    [InlineData("VLC media player", "", "https://www.videolan.org/vlc/")]
    [InlineData("Notepad++ (64-bit x64)", "https://other.example", "https://notepad-plus-plus.org/downloads/")]
    [InlineData("Some App", "https://some.example/", "https://some.example/")]
    [InlineData("Some App", "http://some.example/", null)] [InlineData("Some App", "javascript:alert(1)", null)] [InlineData("Some App", "https://user@some.example/", null)] [InlineData("Steamy Kitchen", "", null)]
    public void Website_of_an_app(string name, string own, string? site) => Assert.Equal(site, Sites.Of(name, own));

    [Fact]
    public void All_websites_are_safe_addresses() => Assert.All(Sites.Get, s => Assert.Equal(s.Site, Sites.Safe(s.Site)));
}
