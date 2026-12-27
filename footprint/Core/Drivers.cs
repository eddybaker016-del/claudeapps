using System.Text.RegularExpressions;

namespace Footprint.Core;

public sealed record DriverUpdate(string Id, string Title, string Hardware, string Model, DateTime Date) { public string Version => Drivers.VersionIn(Title); }
public sealed record Part(string What, string Name, string Note, string Version, DateTime? Date, string Maker, string[] Hardware) { public DriverUpdate? Update { get; init; } }

/// Which driver update belongs to which part of the PC.
public static partial class Drivers
{
    /// Windows puts the version at the end: "Intel - net - 23.170.0.5"
    public static string VersionIn(string title) => Version().Match(title) is { Success: true } m ? m.Value : "";
    [GeneratedRegex(@"\d+(\.\d+)+$")] private static partial Regex Version();

    /// NVIDIA's own number hides in the last five digits: 32.0.15.6614 is 566.14.
    public static string Shown(string name, string version)
    {
        if (!name.Contains("NVIDIA", StringComparison.OrdinalIgnoreCase)) return version;
        var d = version.Replace(".", "");
        return d.Length < 6 ? version : $"{d[^5..^2]}.{d[^2..]}";
    }

    public static bool Old(string what, DateTime? date, DateTime now) => what == "Graphics card" && date is { } d && d < now.AddMonths(-6);

    /// Gives each part its newest update. Left: updates for things that are not in the list of parts.
    public static (List<Part> Parts, List<DriverUpdate> Left) Match(IEnumerable<Part> parts, IEnumerable<DriverUpdate> updates)
    {
        var left = updates.ToList();
        var l = parts.Select(p =>
        {
            var mine = left.Where(u => p.Hardware.Contains(u.Hardware, StringComparer.OrdinalIgnoreCase)).ToList();
            left.RemoveAll(mine.Contains);
            return p with { Update = mine.Where(u => p.Date == null || u.Date.Date > p.Date.Value.Date).MaxBy(u => u.Date) };
        }).ToList();
        return (l, left);
    }
}
