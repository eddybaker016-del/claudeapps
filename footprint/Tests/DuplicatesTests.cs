using Footprint.Core;
namespace Footprint.Tests;

public sealed class DuplicatesTests : IDisposable
{
    readonly string dir = Directory.CreateTempSubdirectory().FullName;
    public void Dispose() => Directory.Delete(dir, true);
    Found Make(string name, byte fill, int size = 400_000, int? odd = null)
    {
        var f = Path.Combine(dir, name); var b = new byte[size]; Array.Fill(b, fill); if (odd is { } o) b[o] ^= 1;
        File.WriteAllBytes(f, b); return new(f, size, DateTime.UtcNow);
    }

    [Fact]
    public void Finds_the_same_content_under_another_name()
    {
        var g = Duplicates.Find([Make("a.mp4", 1), Make("b (1).mp4", 1), Make("c.mp4", 2)]);
        Assert.Equal(["a.mp4", "b (1).mp4"], Assert.Single(g).Select(x => Path.GetFileName(x.Path)).Order());
    }

    [Fact]
    public void One_different_byte_in_the_middle_is_another_file() => Assert.Empty(Duplicates.Find([Make("a", 1), Make("b", 1, odd: 200_000)]));

    [Fact]
    public void The_same_size_alone_says_nothing() => Assert.Empty(Duplicates.Find([Make("a", 1), Make("b", 2)]));

    [Fact]
    public void One_file_under_two_names_takes_space_once()
    {
        var (a, b) = (Make("a", 1), Make("b", 1));
        Assert.Empty(Duplicates.Find([a, b], _ => "the same place on the disk"));
    }

    [Fact]
    public void A_file_that_cannot_be_read_is_left_out() => Assert.Empty(Duplicates.Find([Make("a", 1), new(Path.Combine(dir, "gone"), 400_000, DateTime.UtcNow)]));

    [Fact]
    public void The_most_wasted_space_comes_first()
    {
        var g = Duplicates.Find([Make("a", 1), Make("b", 1), Make("c", 3, 900_000), Make("d", 3, 900_000)]);
        Assert.Equal(900_000, g[0][0].Bytes);
    }

    [Fact]
    public void One_copy_always_stays()
    {
        string[] group = ["a", "b", "c"];
        Assert.True(Duplicates.LeavesOne(group, ["a", "b"], _ => true));
        Assert.False(Duplicates.LeavesOne(group, ["a", "b", "c"], _ => true));
        Assert.False(Duplicates.LeavesOne(group, ["a", "b"], p => p != "c")); // the one meant to stay is gone or changed
    }
}
