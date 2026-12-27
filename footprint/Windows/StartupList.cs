using System.Diagnostics;
using Footprint.Core;
using Microsoft.Win32;

namespace Footprint.Windows;

public sealed record StartupEntry(string Id, string Name, string Command, bool On)
{
    /// What it is, in the words of its own maker.
    public string Note => StartupList.Note(this);
}

/// Programs that open with Windows. Turned on and off the same way Task Manager does it, so both always agree.
public static class StartupList
{
    const string Cv = @"Software\Microsoft\Windows\CurrentVersion\", Cv32 = @"Software\WOW6432Node\Microsoft\Windows\CurrentVersion\", Approved = Cv + @"Explorer\StartupApproved\";

    static IEnumerable<(string Source, RegistryKey Root, string? Run, string State, string? Folder)> Places()
    {
        yield return ("pc", Registry.LocalMachine, Cv + "Run", Approved + "Run", null);
        yield return ("pc32", Registry.LocalMachine, Cv32 + "Run", Approved + "Run32", null);
        yield return ("me", Registry.CurrentUser, Cv + "Run", Approved + "Run", null);
        yield return ("pcfolder", Registry.LocalMachine, null, Approved + "StartupFolder", Environment.GetFolderPath(Environment.SpecialFolder.CommonStartup));
        yield return ("mefolder", Registry.CurrentUser, null, Approved + "StartupFolder", Environment.GetFolderPath(Environment.SpecialFolder.Startup));
    }

    public static List<StartupEntry> All()
    {
        var l = new List<StartupEntry>();
        foreach (var (src, root, run, state, folder) in Places())
        {
            using var s = root.OpenSubKey(state);
            bool On(string n) => s?.GetValue(n) is not byte[] { Length: > 0 } b || (b[0] & 1) == 0; // odd first byte: turned off
            if (run != null)
            {
                using var k = root.OpenSubKey(run);
                foreach (var n in k?.GetValueNames().Where(n => n != "") ?? []) l.Add(new($"{src}|{n}", n, k!.GetValue(n)?.ToString() ?? "", On(n)));
            }
            else if (Directory.Exists(folder))
                foreach (var f in Directory.GetFiles(folder).Where(f => !f.EndsWith("desktop.ini", StringComparison.OrdinalIgnoreCase))) l.Add(new($"{src}|{Path.GetFileName(f)}", Path.GetFileNameWithoutExtension(f), f, On(Path.GetFileName(f))));
        }
        return l;
    }

    public static string Note(StartupEntry e)
    {
        if (e.Name == "SecurityHealth") return "The shield next to the clock. Best left on";
        if (WinPath.Ext(e.Command) == ".lnk") return "A shortcut in the Startup folder";
        var exe = AppRules.Command(Environment.ExpandEnvironmentVariables(e.Command)).Exe;
        try
        {
            if (File.Exists(exe) && FileVersionInfo.GetVersionInfo(exe) is var v && (v.FileDescription?.Trim(), v.CompanyName?.Trim()) is var (what, who))
                return string.Join(", from ", new[] { string.Equals(what, e.Name, StringComparison.OrdinalIgnoreCase) ? "" : what, who }.Where(t => !string.IsNullOrEmpty(t))) is { Length: > 0 } t ? t.Replace(", from from", ", from") : exe;
        }
        catch (Exception x) when (x is IOException or ArgumentException) { }
        return e.Command;
    }

    public static void Turn(string id, bool on)
    {
        if (All().All(e => e.Id != id)) throw new InvalidOperationException("This startup entry is gone");
        var i = id.IndexOf('|');
        var (_, root, _, state, _) = Places().First(p => p.Source == id[..i]);
        using var k = root.CreateSubKey(state);
        var b = new byte[12];
        b[0] = (byte)(on ? 2 : 3);
        if (!on) BitConverter.GetBytes(DateTime.UtcNow.ToFileTimeUtc()).CopyTo(b, 4);
        k.SetValue(id[(i + 1)..], b, RegistryValueKind.Binary);
    }
}
