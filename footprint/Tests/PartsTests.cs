using Footprint.Core;
namespace Footprint.Tests;

public class PartsTests
{
    [Theory]
    [InlineData("NVIDIA GeForce RTX 3070", "32.0.15.6614", "566.14")]
    [InlineData("NVIDIA GeForce GTX 970", "27.21.14.5671", "456.71")]
    [InlineData("AMD Radeon RX 6700 XT", "31.0.24002.92", "31.0.24002.92")]
    public void Shows_the_version_people_know(string card, string raw, string shown) => Assert.Equal(shown, Drivers.Shown(card, raw));

    static readonly Part wifi = new("Wi-Fi", "Intel(R) Wi-Fi 6 AX200 160MHz", "", "23.60.1.2", new(2025, 11, 12), "", [@"PCI\VEN_8086&DEV_2723&SUBSYS_00848086&REV_1A", @"PCI\VEN_8086&DEV_2723"]);

    [Fact]
    public void An_update_goes_with_the_part_it_is_for()
    {
        var u = new DriverUpdate("1", "Intel - net - 23.170.0.5", @"pci\ven_8086&dev_2723", "Intel(R) Wi-Fi 6 AX200", new(2026, 10, 27));
        var (parts, left) = Drivers.Match([wifi], [u]);
        Assert.Equal("23.170.0.5", parts[0].Update!.Version);
        Assert.Empty(left);
    }

    [Fact]
    public void An_older_one_is_no_update()
    {
        var u = new DriverUpdate("1", "Intel - net - 23.20.0.1", @"pci\ven_8086&dev_2723", "Intel", new(2024, 1, 1));
        var (parts, left) = Drivers.Match([wifi], [u]);
        Assert.Null(parts[0].Update);
        Assert.Empty(left);
    }

    [Fact]
    public void Of_two_the_newest_counts()
    {
        DriverUpdate U(string id, string v, int y) => new(id, "Intel - net - " + v, @"PCI\VEN_8086&DEV_2723", "x", new(y, 1, 1));
        Assert.Equal("23.9.0.0", Drivers.Match([wifi], [U("a", "23.9.0.0", 2027), U("b", "23.7.0.0", 2026)]).Parts[0].Update!.Version);
    }

    [Fact]
    public void One_for_a_part_that_is_not_listed_is_still_shown() => Assert.Single(Drivers.Match([wifi], [new("9", "Logitech - Mouse - 1.2.3", @"HID\VID_046D", "Logitech G Pro", new(2026, 5, 1))]).Left);

    [Fact]
    public void A_title_without_a_version_gives_none() => Assert.Equal("", Drivers.VersionIn("Realtek Semiconductor Corp. - Extension"));

    [Fact]
    public void Graphics_driver_gets_old_after_six_months()
    {
        var now = new DateTime(2026, 12, 27);
        Assert.True(Drivers.Old("Graphics card", new(2026, 3, 1), now));
        Assert.False(Drivers.Old("Graphics card", new(2026, 9, 1), now));
        Assert.False(Drivers.Old("Sound", new(2020, 1, 1), now));
        Assert.False(Drivers.Old("Graphics card", null, now));
    }
}
