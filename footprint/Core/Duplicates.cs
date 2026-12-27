using System.Security.Cryptography;

namespace Footprint.Core;

/// Files that hold exactly the same, whatever they are called.
public static class Duplicates
{
    const int Taste = 64 << 10;

    /// place: tells two names of one file on the disk apart from two files. Groups with the most wasted space come first.
    public static List<List<Found>> Find(IEnumerable<Found> files, Func<string, string?>? place = null, CancellationToken stop = default)
    {
        var groups = new List<List<Found>>();
        foreach (var same in files.GroupBy(f => f.Bytes).Where(g => g.Count() > 1))
            foreach (var start in same.GroupBy(f => Hash(f.Path, Taste)).Where(g => g.Key != null && g.Count() > 1))
                foreach (var all in start.GroupBy(f => { stop.ThrowIfCancellationRequested(); return Hash(f.Path); }).Where(g => g.Key != null))
                {
                    var l = all.DistinctBy(f => place?.Invoke(f.Path) ?? f.Path).ToList();
                    if (l.Count > 1) groups.Add(l);
                }
        return [.. groups.OrderByDescending(g => g[0].Bytes * (g.Count - 1))];
    }

    /// The content in one word, or null when the file can't be read.
    public static string? Hash(string path, long? first = null)
    {
        try
        {
            using var s = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete, 1 << 20, FileOptions.SequentialScan);
            if (first is not { } n) return Convert.ToHexString(SHA256.HashData(s));
            var b = new byte[(int)Math.Min(n, s.Length)];
            s.ReadExactly(b);
            return Convert.ToHexString(SHA256.HashData(b));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { return null; }
    }

    /// True when at least one copy is not being deleted, and that one is really still there.
    public static bool LeavesOne(IEnumerable<string> group, IReadOnlyCollection<string> delete, Func<string, bool> still) => group.Any(p => !delete.Contains(p, StringComparer.OrdinalIgnoreCase) && still(p));
}
