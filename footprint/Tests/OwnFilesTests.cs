using Footprint.Core;
namespace Footprint.Tests;

public class OwnFilesTests
{
    static readonly string[] apps = [@"D:\Tools\Blender", @"C:\Users\You\Documents\Portable App"];

    [Theory]
    [InlineData(@"C:\Windows")] [InlineData(@"C:\Program Files")] [InlineData(@"C:\Program Files (x86)")] [InlineData(@"C:\ProgramData")] [InlineData(@"C:\Users")]
    [InlineData(@"C:\Windows.old")] [InlineData(@"C:\$Windows.~BT")] [InlineData(@"D:\$RECYCLE.BIN")] [InlineData(@"D:\System Volume Information")] [InlineData(@"C:\Recovery")]
    [InlineData(@"D:\SteamLibrary")] [InlineData(@"D:\World of Warcraft")] [InlineData(@"D:\XboxGames")] [InlineData(@"D:\FileHistory")] [InlineData(@"D:\WindowsImageBackup")]
    [InlineData(@"D:\WindowsApps")] [InlineData(@"D:\Games")] [InlineData(@"D:\Tools\Blender")] [InlineData(@"D:\Tools\Blender\4.2")] [InlineData(@"C:\Users\You\Documents\Portable App")]
    [InlineData(@"C:\Users\You\AppData")] [InlineData(@"C:\Users\You\Documents\My Games")] [InlineData(@"C:\Users\You\Saved Games")] [InlineData(@"D:\work\.git")] [InlineData(@"D:\work\node_modules")]
    public void Never_looks_in(string folder) => Assert.True(OwnFiles.Skip(folder, apps));

    [Theory]
    [InlineData(@"D:\Videos")] [InlineData(@"D:\Videos\OBS")] [InlineData(@"C:\Users\You\Documents")] [InlineData(@"D:\Phone backup")] [InlineData(@"D:\Tools")] [InlineData(@"D:\Windows wallpapers")]
    public void Looks_in(string folder) => Assert.False(OwnFiles.Skip(folder, apps));

    [Fact]
    public void A_folder_with_a_program_in_it_is_a_program()
    {
        Assert.True(OwnFiles.IsProgram(["game.exe", "engine.dll", "data.pak"]));
        Assert.True(OwnFiles.IsProgram(["UnityPlayer.dll", "x.exe"]));
        Assert.False(OwnFiles.IsProgram(["Discord setup.exe", "holiday.mp4"]));
        Assert.False(OwnFiles.IsProgram(["a.mkv", "b.mkv"]));
    }

    [Theory]
    [InlineData("film.mkv", FileAttributes.Normal, true)]
    [InlineData("film.mkv", FileAttributes.Archive | FileAttributes.NotContentIndexed, true)]
    [InlineData("film.mkv", FileAttributes.System, false)]
    [InlineData("film.mkv", FileAttributes.Offline, false)]
    [InlineData("film.mkv", (FileAttributes)0x400000, false)] // only online
    [InlineData("film.mkv", (FileAttributes)0x40000, false)]
    [InlineData("pagefile.sys", FileAttributes.Normal, false)]
    [InlineData("driver.dll", FileAttributes.Normal, false)]
    [InlineData("film.mkv.crdownload", FileAttributes.Normal, false)]
    [InlineData("setup.part", FileAttributes.Normal, false)]
    public void Only_whole_files_of_the_person(string name, FileAttributes a, bool ok) => Assert.Equal(ok, OwnFiles.Counts(name, a));
}
