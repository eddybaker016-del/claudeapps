using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;
using System.Security;
using Microsoft.Win32;
using Microsoft.Win32.SafeHandles;

namespace Footprint.Windows;

/// Reading the registry without tripping over keys that are locked or vanish meanwhile.
static class Reg
{
    static T Safe<T>(Func<T> f, T none) { try { return f(); } catch (Exception e) when (e is SecurityException or IOException or UnauthorizedAccessException or ObjectDisposedException) { return none; } }

    public static RegistryKey? Open(RegistryKey k, string n) => Safe(() => k.OpenSubKey(n), null);
    public static string[] Keys(RegistryKey k) => Safe(k.GetSubKeyNames, []);
    public static string[] Values(RegistryKey k) => Safe(k.GetValueNames, []);
    public static string Text(RegistryKey k, string n) => Safe(() => k.GetValue(n), null) switch { string s => s, string[] l => string.Join('\n', l), _ => "" };

    /// Everyone who has signed in, by their Windows number.
    public static IEnumerable<string> Users() => Keys(Registry.Users).Where(s => s.StartsWith("S-1-5-21-") && !s.EndsWith("_Classes"));

    /// HKLM\a\b or HKU\S-1-5-21-…\a\b
    public static (RegistryKey Root, string Sub) Split(string path)
    {
        var i = path.IndexOf('\\');
        return (i < 0 ? "" : path[..i]) switch { "HKLM" => (Registry.LocalMachine, path[(i + 1)..]), "HKU" => (Registry.Users, path[(i + 1)..]), _ => throw new InvalidOperationException("Unknown registry root") };
    }

    public static DateTime? Changed(RegistryKey k) => Safe<DateTime?>(() =>
        RegQueryInfoKey(k.Handle, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, out var t) == 0 ? DateTime.FromFileTimeUtc(((long)t.dwHighDateTime << 32) | (uint)t.dwLowDateTime) : null, null);

    /// The words in a key and the first levels below it: enough to see which program it talks about.
    public static string Says(RegistryKey k, int depth = 3)
    {
        var l = new List<string>();
        void Read(RegistryKey r, int d)
        {
            foreach (var n in Values(r).Take(60)) if (Text(r, n) is { Length: > 2 } t) l.Add(t.Length > 500 ? t[..500] : t);
            if (d > 0) foreach (var n in Keys(r).Take(40)) { if (l.Count > 400) return; using var c = Open(r, n); if (c != null) Read(c, d - 1); }
        }
        Read(k, depth);
        return string.Join('\n', l);
    }

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, EntryPoint = "RegQueryInfoKeyW")]
    static extern int RegQueryInfoKey(SafeRegistryHandle k, nint cls, nint clsLen, nint reserved, nint keys, nint maxKey, nint maxCls, nint values, nint maxName, nint maxValue, nint security, out FILETIME written);
}
