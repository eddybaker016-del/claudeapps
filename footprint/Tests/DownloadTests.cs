using Footprint.Core;
using Xunit;

public class DownloadTests
{
    readonly Store s = new(":memory:");
    readonly Dictionary<string, FileFacts> disk = new(StringComparer.OrdinalIgnoreCase);
    readonly HashSet<string> away = [];
    readonly DownloadList l;
    readonly DateTime t = new(2026, 12, 23, 12, 0, 0, DateTimeKind.Utc);
    const string Dl = @"C:\Users\E\Downloads\", Desk = @"C:\Users\E\Desktop\", Vid = @"D:\Videos\";
    public DownloadTests() => l = new(s, p => disk.GetValueOrDefault(p), p => !away.Contains(p[..2]));

    void Saved(string path, long bytes = 500, int minute = 0, string url = "https://tube.example/x") { disk[path] = new(t.AddMinutes(minute), t.AddMinutes(minute), bytes, url); l.Arrived(path); }
    /// Windows gives a copy a new creation time, but keeps when it was last changed.
    void Copy(string from, string to) { disk[to] = disk[from] with { Made = t.AddHours(5) }; l.Placed(to); }
    void Move(string from, string to) { disk[to] = disk[from]; disk.Remove(from); l.Placed(to); }
    DownloadLine One() => Assert.Single(l.All());

    [Fact] public void A_download_has_one_line_with_where_it_is() { Saved(Desk + "clip.mp4"); Assert.Equal([Desk + "clip.mp4"], One().Places); Assert.Equal(("https://tube.example/x", 500L), (One().Url, One().Bytes)); }
    [Fact] public void A_copy_is_noted_on_the_same_line() { Saved(Dl + "clip.mp4"); Copy(Dl + "clip.mp4", Desk + "clip.mp4"); Assert.Equal([Dl + "clip.mp4", Desk + "clip.mp4"], One().Places); }
    [Fact] public void A_moved_or_renamed_file_shows_its_new_place()
    {
        Saved(Dl + "clip.mp4"); Move(Dl + "clip.mp4", Desk + "clip.mp4"); Assert.Equal([Desk + "clip.mp4"], One().Places);
        Move(Desk + "clip.mp4", Desk + "Birthday.mp4"); Assert.Equal([Desk + "Birthday.mp4"], One().Places);
    }
    [Fact] public void Moving_to_another_drive_is_a_copy_first() { Saved(Dl + "clip.mp4"); Copy(Dl + "clip.mp4", Vid + "clip.mp4"); disk.Remove(Dl + "clip.mp4"); Assert.Equal([Vid + "clip.mp4"], One().Places); }
    [Fact] public void A_copy_inside_downloads_is_not_a_second_download() { Saved(Dl + "clip.mp4"); disk[Dl + "clip - Copy.mp4"] = disk[Dl + "clip.mp4"] with { Made = t.AddHours(1) }; l.Arrived(Dl + "clip - Copy.mp4"); Assert.Equal(2, One().Places.Count); }
    [Fact] public void Downloading_the_same_thing_again_is_a_second_download() { Saved(Dl + "clip.mp4"); Saved(Dl + "clip (1).mp4", minute: 9); Assert.Equal(2, l.All().Count); }
    [Fact] public void A_new_download_with_the_name_of_one_that_was_moved_keeps_both()
    {
        Saved(Dl + "clip.mp4"); Copy(Dl + "clip.mp4", Vid + "clip.mp4"); disk.Remove(Dl + "clip.mp4"); Saved(Dl + "clip.mp4", 900, 30, "https://other.example/");
        Assert.Equal([(Dl + "clip.mp4", 900L), (Vid + "clip.mp4", 500L)], l.All().Select(d => (Assert.Single(d.Places), d.Bytes)));
    }
    [Fact] public void Files_that_were_never_downloaded_are_left_out() { disk[Desk + "mine.txt"] = new(t, t, 3, ""); l.Placed(Desk + "mine.txt"); Assert.Empty(l.All()); }
    [Fact] public void A_deleted_download_stays_with_its_last_place() { Saved(Dl + "clip.mp4"); disk.Clear(); Assert.Empty(One().Places); Assert.Equal(Dl + "clip.mp4", One().Path); }
    [Fact] public void An_unplugged_drive_is_not_a_deleted_file() { Saved(Vid + "clip.mp4"); disk.Clear(); away.Add("D:"); Assert.True(One().Away); Assert.Empty(One().Places); }
    [Fact] public void Copies_are_found_again_after_a_restart_and_reported_once() { Saved(Dl + "clip.mp4"); Copy(Dl + "clip.mp4", Desk + "a.mp4"); l.Placed(Desk + "a.mp4"); Assert.Equal(2, new DownloadList(s, p => disk.GetValueOrDefault(p), _ => true).All().Single().Places.Count); }
    [Fact] public void Downloads_from_before_this_version_are_matched_by_name_and_size()
    {
        s.Download(Dl + "old.zip", "", t, 77); disk[Desk + "old.zip"] = new(t, t, 77, ""); l.Placed(Desk + "old.zip"); Assert.Equal([Desk + "old.zip"], One().Places);
        disk[Desk + "other.zip"] = new(t, t, 77, ""); s.Download(Dl + "x.zip", "", t, 77); l.Placed(Desk + "other.zip"); Assert.Equal(2, l.All().Count); Assert.DoesNotContain(l.All(), d => d.Places.Contains(Desk + "other.zip"));
    }
    [Fact] public void An_older_list_gets_the_new_column()
    {
        var f = Path.GetTempFileName();
        using (var c = new Microsoft.Data.Sqlite.SqliteConnection($"Data Source={f};Pooling=False")) { c.Open(); using var q = c.CreateCommand(); q.CommandText = "CREATE TABLE download(path TEXT PRIMARY KEY COLLATE NOCASE, url TEXT NOT NULL, at TEXT NOT NULL, bytes INT NOT NULL) WITHOUT ROWID; INSERT INTO download VALUES('C:\\a.zip','','2026-12-20T10:00:00.0000000Z',7)"; q.ExecuteNonQuery(); }
        for (var i = 0; i < 2; i++) { using var o = new Store(f); Assert.Null(o.Downloads().Single().Written); }
        File.Delete(f);
    }
}

public class DownloadEngineTests
{
    sealed class PC : Bench;
    readonly PC b = new();
    readonly List<string> got = [], put = [];
    public DownloadEngineTests() { b.E.Downloaded += got.Add; b.E.Placed += put.Add; b.E.Seed(9, 1, @"C:\Program Files\Google\Chrome\Application\chrome.exe"); }

    [Fact] public void What_a_browser_saves_in_any_folder_is_a_download()
    {
        b.Make(9, @"D:\Films\Unconfirmed 1.crdownload"); b.Pc.Files.Remove(@"D:\Films\Unconfirmed 1.crdownload"); b.Pc.Files.Add(@"D:\Films\clip.mp4"); b.E.Renamed(9, @"D:\Films\clip.mp4", b.At(2));
        b.Make(9, @"C:\Users\E\Desktop\pic.png"); b.Make(9, @"C:\Users\E\AppData\Local\Google\Chrome\User Data\x"); b.Make(9, @"C:\ProgramData\Google\y"); b.Make(9, @"C:\Users\E\Desktop\half.crdownload");
        b.E.Tick(b.At(9)); Assert.Equal([@"C:\Users\E\Desktop\pic.png", @"D:\Films\clip.mp4"], got.Order()); Assert.Empty(put);
    }
    [Fact] public void What_you_copy_or_move_yourself_is_looked_up_but_is_no_download()
    {
        b.Make(1, @"D:\Films\clip.mp4"); b.Make(1, @"C:\Users\E\AppData\Local\z"); b.E.Tick(b.At(9)); Assert.Empty(got); Assert.Contains(@"D:\Films\clip.mp4", put);
    }
    [Fact] public void Other_programs_saving_files_are_not_browsers() { b.E.Seed(8, 1, @"C:\x\word.exe"); b.Make(8, @"D:\letter.docx"); b.E.Tick(b.At(9)); Assert.Empty(got); Assert.Empty(put); }
}
