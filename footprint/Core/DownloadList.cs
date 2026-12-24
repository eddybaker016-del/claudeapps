namespace Footprint.Core;

/// What the disk says about a file. Written is when it was last changed: a copy keeps that, a new download does not.
public sealed record FileFacts(DateTime Made, DateTime Written, long Bytes, string Url);
/// Places: where the file is now, first the original. Path: where it was last seen. Away: its drive is not plugged in.
public sealed record DownloadLine(string Path, string Url, DateTime At, long Bytes, List<string> Places, bool Away);

/// One line per download, also when the file is moved, renamed or copied afterwards.
public sealed class DownloadList(Store store, Func<string, FileFacts?> look, Func<string, bool> driveReady)
{
    readonly Lock one = new(); // the page and the watcher both add to it
    static bool Near(DateTime a, DateTime b) => (a - b).Duration() <= TimeSpan.FromSeconds(2); // some USB sticks round to two seconds

    /// A browser saved this file, or it was found in the Downloads folder.
    public void Arrived(string path)
    {
        if (look(path) is not { } f) return;
        lock (one) Add(path, f);
    }
    void Add(string path, FileFacts f)
    {
        if (store.DownloadAt(path) is { } was)
        {
            // Another file under the name of one that was moved away: that one keeps its line, at its new place.
            if (!Same(was.At, was.Bytes, was.Written, f) && store.PlacesOf(path).FirstOrDefault(p => look(p) != null) is { } now) store.MoveDownload(path, now);
        }
        else if (Known(path, f) is { } original) { store.PlaceDownload(original, path); return; }
        store.Download(path, f.Url, f.Made, f.Bytes, f.Written);
    }

    /// You copied, moved or renamed this file. Only matters when it is one of the downloads.
    public void Placed(string path)
    {
        lock (one) if (look(path) is { } f && store.DownloadAt(path) == null && Known(path, f) is { } original) store.PlaceDownload(original, path);
    }

    static bool Same(DateTime at, long bytes, DateTime? written, FileFacts f) => Near(at, f.Made) || (bytes == f.Bytes && written is { } w && Near(w, f.Written));
    /// The download this file is a copy of. The first list had no change times, so there the name must match too.
    string? Known(string path, FileFacts f) => f.Bytes == 0 ? null : store.DownloadsOf(f.Bytes)
        .Where(d => !WinPath.Same(d.Path, path) && (d.Written is { } w ? Near(w, f.Written) : WinPath.Name(d.Path).Equals(WinPath.Name(path), StringComparison.OrdinalIgnoreCase))).Select(d => d.Path).FirstOrDefault();

    public List<DownloadLine> All()
    {
        var copies = store.Places();
        return store.Downloads().Select(d =>
        {
            var known = copies[d.Path].ToList();
            // A different file can have taken the old name since.
            var there = look(d.Path) is { } f && (known.Count == 0 || Same(d.At, d.Bytes, d.Written, f));
            var places = known.Where(p => look(p) != null).ToList();
            if (there) places.Insert(0, d.Path);
            return new DownloadLine(d.Path, d.Url, d.At, d.Bytes, places, places.Count == 0 && known.Append(d.Path).Any(p => !driveReady(p)));
        }).ToList();
    }
}
