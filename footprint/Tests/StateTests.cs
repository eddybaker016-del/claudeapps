using Footprint.Core;
namespace Footprint.Tests;

public sealed class StateTests : IDisposable
{
    readonly string file = Path.Combine(Path.GetTempPath(), Guid.NewGuid() + ".json");
    public void Dispose() { File.Delete(file); foreach (var f in Directory.GetFiles(Path.GetTempPath(), Path.GetFileName(file) + "*")) File.Delete(f); }
    static readonly DateTime now = new(2026, 12, 27, 12, 0, 0, DateTimeKind.Utc);

    [Fact]
    public void Remembers_what_was_freed()
    {
        var b = new StateFile(file);
        b.Change(s => s.Freed(100, now.AddMonths(-1)));
        b.Change(s => s.Freed(50, now));
        var s = new StateFile(file).Read();
        Assert.Equal((150L, now), (s.Total, s.Cleaned));
        Assert.Equal([("Aug", 0L), ("Sep", 0L), ("Oct", 0L), ("Nov", 100L), ("Dec", 50L)], s.LastMonths(now));
    }

    [Fact]
    public void A_damaged_file_is_put_aside()
    {
        File.WriteAllText(file, "{ nonsense");
        Assert.Equal(0, new StateFile(file).Read().Total);
        Assert.Single(Directory.GetFiles(Path.GetTempPath(), Path.GetFileName(file) + ".damaged*"));
    }

    [Fact]
    public void Automatic_cleaning_is_off_until_turned_on() => Assert.False(new State().CleanDue(now, .01));

    [Fact]
    public void Cleans_once_a_week()
    {
        var s = new State { AutoWeek = true };
        Assert.True(s.CleanDue(now, .5));
        s.AutoCleaned = now.AddDays(-6);
        Assert.False(s.CleanDue(now, .5));
        s.AutoCleaned = now.AddDays(-7).AddHours(1); // the task never starts at exactly the same minute
        Assert.True(s.CleanDue(now, .5));
    }

    [Fact]
    public void Cleans_when_almost_full_but_not_all_day()
    {
        var s = new State { AutoFull = true };
        Assert.False(s.CleanDue(now, .11));
        Assert.True(s.CleanDue(now, .09));
        s.AutoCleaned = now.AddHours(-3);
        Assert.False(s.CleanDue(now, .09));
        s.AutoCleaned = now.AddDays(-1);
        Assert.True(s.CleanDue(now, .09));
    }

    [Fact]
    public void Looks_for_updates_once_a_week_unless_turned_off()
    {
        var s = new State();
        Assert.True(s.CheckDue(now));
        s.Checked = now.AddDays(-3);
        Assert.False(s.CheckDue(now));
        Assert.False(new State { Weekly = false }.CheckDue(now));
    }

    [Fact]
    public void Tells_about_an_update_once()
    {
        var s = new State { Apps = [new("a", "VLC", "1", "2")], Drivers = [new("d", "Intel - net - 5", "x", "Wi-Fi", now)], Hidden = ["h"] };
        Assert.Equal(2, s.News());
        Assert.Equal(0, s.News());
        s.Apps = [new("a", "VLC", "2", "3")];
        Assert.Equal(1, s.News());
        s.Drivers = [new("h", "Hidden one", "x", "y", now)];
        Assert.Equal(0, s.News());
    }
}
