namespace Footprint.Core;

/// Windows path helpers that work on plain strings, so the logic can be tested on any system.
public static class WinPath
{
    public static string Norm(string p)
    {
        p = p.Replace('/', '\\');
        if (p.StartsWith(@"\\?\")) p = p[4..];
        return p.Length > 3 ? p.TrimEnd('\\') : p;
    }

    public static bool Same(string a, string b) => string.Equals(Norm(a), Norm(b), StringComparison.OrdinalIgnoreCase);

    public static bool IsUnder(string path, string dir)
    {
        path = Norm(path);
        dir = Norm(dir).TrimEnd('\\');
        return path.Length > dir.Length && path[dir.Length] == '\\' && path.StartsWith(dir, StringComparison.OrdinalIgnoreCase);
    }

    public static string Name(string p) { p = Norm(p); return p[(p.LastIndexOf('\\') + 1)..]; }

    public static string? Parent(string p)
    {
        p = Norm(p);
        var i = p.LastIndexOf('\\');
        return i < 0 || (i == 2 && p.Length <= 3) ? null : i == 2 ? p[..3] : p[..i];
    }

    public static string Ext(string p) { var n = Name(p); var i = n.LastIndexOf('.'); return i < 0 ? "" : n[i..].ToLowerInvariant(); }

    public static bool Has(string path, string part) => (Norm(path) + "\\").Contains(part, StringComparison.OrdinalIgnoreCase);
}
