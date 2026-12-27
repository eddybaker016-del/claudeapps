namespace Footprint.Core;

public sealed record AppUpdate(string Id, string Name, string Version, string Next);

/// Reads what winget, Windows' own tool for installing apps, writes.
public static class Winget
{
    /// The first table. The second one holds apps that update themselves. Columns are found by where the header's words start, so any language works.
    public static List<AppUpdate> Read(string text)
    {
        var lines = text.Replace("\r\n", "\n").Split('\n').Select(l => l[(l.LastIndexOf('\r') + 1)..]).ToList();
        var line = lines.FindIndex(l => l.Trim().Length > 20 && l.Trim().All(c => c == '-'));
        if (line < 1) return [];
        var head = lines[line - 1];
        var at = Enumerable.Range(0, head.Length).Where(i => head[i] != ' ' && (i == 0 || head[i - 1] == ' ')).ToList();
        if (at.Count is not (4 or 5)) return [];
        var found = new List<AppUpdate>();
        foreach (var l in lines.Skip(line + 1))
        {
            if (l.Length <= at[3] || l[at[1] - 1] != ' ' || l[at[1]] == ' ') break; // the count under the table
            string Cell(int c) => (c + 1 < at.Count ? l[at[c]..Math.Min(l.Length, at[c + 1])] : l[at[c]..]).Trim();
            var u = new AppUpdate(Cell(1), Cell(0), Cell(2), Cell(3));
            if (u.Id.Contains(' ') || u.Id == "" || u.Next == "") break;
            found.Add(u);
        }
        return found;
    }

    /// winget cuts long ids off with "…". The full one is looked up, and an app is left out when it could be two.
    public static List<AppUpdate> Complete(IEnumerable<AppUpdate> l, IReadOnlyCollection<string> ids) =>
        [.. l.Select(u => !u.Id.EndsWith('…') ? u : ids.Where(i => i.StartsWith(u.Id[..^1], StringComparison.OrdinalIgnoreCase)).Take(2).ToList() is [var one] ? u with { Id = one } : null).OfType<AppUpdate>()];

    /// Null when the update was installed.
    public static string? Why(int code) => unchecked((uint)code) switch
    {
        0 or 0x8A150109 or 0x8A15010B => null, // the last two: finished after a restart
        0x8A150101 or 0x8A150103 or 0x8A150111 => "It is open. Close it, then update again.",
        0x8A150102 => "Another install is still going. Try again in a moment.",
        0x8A150105 => "There is not enough space on the drive.",
        0x8A150107 or 0x8A150008 => "It could not be downloaded. Check your internet, then try again.",
        0x8A15010A => "Restart the PC first, then update again.",
        0x8A15010C => "You cancelled it.",
        0x8A15010D or 0x8A15002B => "It was up to date already.",
        _ => $"Its installer stopped with a problem (0x{code:X8})."
    };
}
