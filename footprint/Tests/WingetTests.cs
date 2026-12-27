using Footprint.Core;
namespace Footprint.Tests;

public class WingetTests
{
    const string Table = """

           - 
           \ 
        Name                          Id                        Version   Available Source
        ----------------------------------------------------------------------------------
        VLC media player              VideoLAN.VLC              3.0.20    3.0.21    winget
        Notepad++ (64-bit x64)        Notepad++.Notepad++       8.6.9     8.7.4     winget
        Microsoft Visual C++ 2015-20… Microsoft.VCRedist.2015+… 14.38.33… 14.42.34… winget
        3 upgrades available.

        The following packages have an upgrade available, but require explicit targeting for upgrade:
        Name    Id              Version Available Source
        ------------------------------------------------
        Discord Discord.Discord 1.0.9   1.0.10    winget
        """;

    [Fact]
    public void Reads_the_list()
    {
        var l = Winget.Read(Table);
        Assert.Equal(new AppUpdate("VideoLAN.VLC", "VLC media player", "3.0.20", "3.0.21"), l[0]);
        Assert.Equal(new AppUpdate("Notepad++.Notepad++", "Notepad++ (64-bit x64)", "8.6.9", "8.7.4"), l[1]);
        Assert.Equal(3, l.Count); // ones that must be asked for by name update themselves
    }

    [Fact]
    public void Other_languages_have_the_same_columns()
    {
        var l = Winget.Read("""
            Nom              ID           Version Disponible Source
            -------------------------------------------------------
            VLC media player VideoLAN.VLC 3.0.20  3.0.21     winget
            1 mises à niveau disponibles.
            """);
        Assert.Equal(new AppUpdate("VideoLAN.VLC", "VLC media player", "3.0.20", "3.0.21"), Assert.Single(l));
    }

    [Fact]
    public void Nothing_to_update_is_an_empty_list() => Assert.Empty(Winget.Read("No installed package found matching input criteria."));

    [Fact]
    public void A_cut_off_id_is_completed_or_left_out()
    {
        var l = Winget.Read(Table);
        Assert.Equal("Microsoft.VCRedist.2015+.x64", Winget.Complete(l, ["Microsoft.VCRedist.2015+.x64", "VideoLAN.VLC"])[2].Id);
        Assert.Equal(2, Winget.Complete(l, ["Microsoft.VCRedist.2015+.x64", "Microsoft.VCRedist.2015+.x86"]).Count); // could be either
        Assert.Equal(2, Winget.Complete(l, []).Count);
    }

    [Theory]
    [InlineData(0x8A150101, "It is open. Close it, then update again.")]
    [InlineData(0x8A150111, "It is open. Close it, then update again.")]
    [InlineData(0x8A15010C, "You cancelled it.")]
    [InlineData(0x8A150109, null)] // done after a restart
    [InlineData(0u, null)]
    public void Says_why_in_plain_words(uint code, string? why) => Assert.Equal(why, Winget.Why(unchecked((int)code)));
}
