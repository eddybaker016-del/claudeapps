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

    public static DateTime? Changed(RegistryKey k) => Safe<DateTime?>(() =>
        RegQueryInfoKey(k.Handle, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, out var t) == 0 ? DateTime.FromFileTimeUtc(((long)t.dwHighDateTime << 32) | (uint)t.dwLowDateTime) : null, null);

    [DllImport("advapi32.dll", CharSet = CharSet.Unicode, EntryPoint = "RegQueryInfoKeyW")]
    static extern int RegQueryInfoKey(SafeRegistryHandle k, nint cls, nint clsLen, nint reserved, nint keys, nint maxKey, nint maxCls, nint values, nint maxName, nint maxValue, nint security, out FILETIME written);
}
