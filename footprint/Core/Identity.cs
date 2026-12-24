using System.Text.RegularExpressions;

namespace Footprint.Core;

/// Decides which folder, uninstall entry and system things belong to one install.
public static partial class Identity
{
    // Folders inside a program that say nothing about which program it is.
    static readonly HashSet<string> inner = new(StringComparer.OrdinalIgnoreCase) { "bin", "app", "lib", "x64", "x86", "win64", "win32", "current", "application", "resources", "data", "program", "files", "plugins" };
    static readonly HashSet<string> dull = new(StringComparer.OrdinalIgnoreCase) { "the", "and", "for", "setup", "install", "installer", "uninstall", "uninstaller", "unins000", "update", "updater", "helper", "launcher", "windows", "microsoft", "software", "service", "user", "free", "tool", "tools", "game", "games", "http", "https", "file", "files", "beta", "open", "new" };

    /// The folder that stands for the program: where most files went, as deep as they all agree on.
    public static string MainFolder(IEnumerable<string> files)
    {
        var best = files.Select(f => WinPath.Norm(f).Split('\\')).Select(s => (Parts: s, Depth: Root(s))).Where(x => x.Depth > 0 && x.Parts.Length > x.Depth)
            .GroupBy(x => string.Join('\\', x.Parts[..x.Depth]), StringComparer.OrdinalIgnoreCase).MaxBy(g => g.Count());
        if (best == null) return "";
        var (folder, depth) = (best.Key, best.First().Depth);
        var all = best.Select(x => x.Parts).ToList();
        while (all.All(s => s.Length > depth + 1 && s[depth].Equals(all[0][depth], StringComparison.OrdinalIgnoreCase)) && !inner.Contains(all[0][depth]) && depth < 6)
            folder += "\\" + all[0][depth++];
        return Rules.Generic(folder) ? "" : folder;
    }

    /// How many path parts make the first folder that can belong to one program. 0: nowhere.
    static int Root(string[] s)
    {
        if (s.Length < 3 || s[0].Length != 2) return 0;
        for (var n = 2; n < s.Length && n <= 7; n++) if (!Rules.Generic(string.Join('\\', s[..n]))) return n;
        // Only shared folders all the way down, such as D:\Games.
        return 0;
    }

    /// Words that name this install: its folder, its maker's folder, its programs, its entry and its setup file.
    public static HashSet<string> Words(string folder, IEnumerable<string> files, params string?[] names)
    {
        var w = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        void Take(string? s) { if (s is { Length: >= 3 } && !dull.Contains(s) && !inner.Contains(s) && !s.All(c => char.IsDigit(c) || c == '.')) w.Add(s); }
        for (var f = folder; f is { Length: > 3 } && !Rules.Generic(f); f = WinPath.Parent(f)) Take(WinPath.Name(f));
        foreach (var x in files.Where(f => WinPath.Ext(f) == ".exe" && !Rules.IsUninstaller(f)).Take(200)) Take(WinPath.Name(x)[..^4]);
        foreach (var n in names.OfType<string>()) { Take(n); Take(Rules.PlainName(n)); foreach (var part in Split(n)) Take(part); }
        return w;
    }
    static string[] Split(string s) => s.Split([' ', '-', '_', '.', '(', ')', ',', '\\'], StringSplitOptions.RemoveEmptyEntries);

    /// 2: it points at the install's own files. 1: it carries its name. 0: neither, so it proves nothing.
    public static int Mentions(Thing x, string folder, IReadOnlyCollection<string> exes, IReadOnlySet<string> words)
    {
        if (folder != "" && (Contains(x.Text, folder) || Contains(x.Text, folder.Replace('\\', '/')))) return 2;
        if (x.Text.Length > 0 && exes.Any(e => Contains(x.Text, e))) return 2;
        if (x.Kind != ItemKind.Registry) return words.Contains(WinPath.Name(x.Path)) ? 1 : 0;
        var parts = x.Path.Split('\\');
        return parts.Skip(2).Any(p => words.Contains(p) || (Split(p) is [var first, ..] && first.Length < p.Length && words.Contains(first))) ? 1 : 0;
    }
    static bool Contains(string text, string path)
    {
        for (var i = text.IndexOf(path, StringComparison.OrdinalIgnoreCase); i >= 0; i = text.IndexOf(path, i + 1, StringComparison.OrdinalIgnoreCase))
            if (i + path.Length == text.Length || !(char.IsLetterOrDigit(text[i + path.Length]) || text[i + path.Length] is ' ' or '-' or '_' or '.' && path[^4..][0] != '.')) return true;
        return false;
    }

    /// The folder an uninstall entry talks about, or "".
    public static string FolderOf(UninstallEntry e)
    {
        if (!Rules.Generic(e.Folder)) return WinPath.Norm(e.Folder);
        foreach (var c in new[] { e.Icon, e.Command })
            if (ProgramIn(c) is { } exe && !WinPath.IsUnder(exe, @"C:\Windows") && WinPath.Parent(exe) is { } d && !Rules.Generic(d)) return d;
        return "";
    }

    [GeneratedRegex(@"[A-Za-z]:\\[^""|<>*?\r\n]+?\.(exe|dll|sys|bat|cmd|vbs|ps1|js)(?![A-Za-z0-9])", RegexOptions.IgnoreCase)]
    private static partial Regex ProgramPath();
    /// The first program file named in a command.
    public static string? ProgramIn(string text) => ProgramPath().Match(text) is { Success: true } m ? m.Value : null;

    [GeneratedRegex(@"\b(setup|installer|install|web)\b", RegexOptions.IgnoreCase)]
    private static partial Regex SetupWord();
    /// A setup's own product name, without "Setup". Null when it only names Windows.
    public static string? Friendly(string? product)
    {
        if (product == null || product.Contains("Windows", StringComparison.OrdinalIgnoreCase)) return null;
        var n = string.Join(' ', SetupWord().Replace(product, " ").Split(' ', StringSplitOptions.RemoveEmptyEntries)).Trim(' ', '-');
        return n == "" ? null : n;
    }
}
