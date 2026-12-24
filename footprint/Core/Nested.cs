using System.Text.RegularExpressions;

namespace Footprint.Core;

/// Something that lives inside another program: a Steam game, a mod, a WoW addon.
public sealed record Nest(ProgramKind Kind, string Folder, string HostFolder);

public static partial class Nested
{
    [GeneratedRegex(@"^(?<steam>.+?)\\steamapps\\common\\(?<game>[^\\]+)(\\(?<mods>mods)\\(?<mod>[^\\]+)\\.+)?", RegexOptions.IgnoreCase)]
    private static partial Regex SteamGame();
    [GeneratedRegex(@"^(?<steam>.+?)\\steamapps\\workshop\\content\\(?<app>\d+)\\(?<id>\d+)\\.", RegexOptions.IgnoreCase)]
    private static partial Regex Workshop();
    [GeneratedRegex(@"^(?<wow>.+?)\\(?<ver>_[a-z_]+_)\\Interface\\AddOns\\(?<addon>[^\\]+)\\.", RegexOptions.IgnoreCase)]
    private static partial Regex Addon();
    [GeneratedRegex("\"(?<k>[^\"]+)\"\\s+\"(?<v>[^\"]*)\"")]
    private static partial Regex Acf();
    [GeneratedRegex(@"\|c[0-9a-fA-F]{8}|\|r|\|T.*?\|t")]
    private static partial Regex WowColor();

    /// The chain from the outside in, such as Steam game then mod. Empty for an ordinary file.
    public static List<Nest> Of(string path, Func<string, string?> steamGameByAppId)
    {
        path = WinPath.Norm(path);
        var m = Addon().Match(path);
        if (m.Success)
        {
            var dir = $@"{m.Groups["wow"].Value}\{m.Groups["ver"].Value}\Interface\AddOns\";
            return [new(ProgramKind.Addon, dir + m.Groups["addon"].Value, m.Groups["wow"].Value)];
        }
        m = Workshop().Match(path);
        if (m.Success)
        {
            var steam = m.Groups["steam"].Value;
            var mod = $@"{steam}\steamapps\workshop\content\{m.Groups["app"].Value}\{m.Groups["id"].Value}";
            var game = steamGameByAppId(m.Groups["app"].Value) is { } g ? $@"{steam}\steamapps\common\{g}" : null;
            return game == null ? [new(ProgramKind.Mod, mod, steam)] : [new(ProgramKind.Game, game, steam), new(ProgramKind.Mod, mod, game)];
        }
        m = SteamGame().Match(path);
        if (m.Success && !WinPath.Same(path, $@"{m.Groups["steam"].Value}\steamapps\common\{m.Groups["game"].Value}"))
        {
            var game = $@"{m.Groups["steam"].Value}\steamapps\common\{m.Groups["game"].Value}";
            var l = new List<Nest> { new(ProgramKind.Game, game, m.Groups["steam"].Value) };
            if (m.Groups["mod"].Success) l.Add(new(ProgramKind.Mod, $@"{game}\{m.Groups["mods"].Value}\{m.Groups["mod"].Value}", game));
            return l;
        }
        return [];
    }

    /// Top-level values of a Steam appmanifest_*.acf file: appid, name, installdir.
    public static Dictionary<string, string> ParseAcf(string text)
    {
        var d = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (Match m in Acf().Matches(text)) d.TryAdd(m.Groups["k"].Value, m.Groups["v"].Value);
        return d;
    }

    /// Steam's number for a game it still has installed. Steam must remove those itself, or it keeps showing them.
    public static string? SteamId(TrackedProgram p, Func<string, IEnumerable<string>> manifests)
    {
        var i = p.Folder.IndexOf(@"\steamapps\common\", StringComparison.OrdinalIgnoreCase);
        if (p.Kind != ProgramKind.Game || i < 0) return null;
        return manifests(p.Folder[..(i + 10)]).Select(ParseAcf).FirstOrDefault(m => m.GetValueOrDefault("installdir", "").Equals(WinPath.Name(p.Folder), StringComparison.OrdinalIgnoreCase))?.GetValueOrDefault("appid");
    }

    /// The addon's title from its .toc file, without WoW's colour codes.
    public static string? TocTitle(string toc)
    {
        foreach (var line in toc.Split('\n'))
        {
            var t = line.Trim().TrimStart('\uFEFF');
            if (!t.StartsWith("##")) continue;
            t = t[2..].Trim();
            if (t.StartsWith("Title:", StringComparison.OrdinalIgnoreCase)) return WowColor().Replace(t[6..], "").Trim() is { Length: > 0 } s ? s : null;
        }
        return null;
    }
}
