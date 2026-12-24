using System.Text.RegularExpressions;
using System.Xml.Linq;

namespace Footprint.Core;

public sealed record FolderRow(string Path, long Bytes, int Files, bool Folder);
public sealed record FolderView(string? Dir, List<string> Up, long Bytes, int Files, List<FolderRow> Rows, int More);

/// Sizes of a few places and everything below them. Read once, then opened level by level. Never leaves those places.
public sealed class FolderTree(IReadOnlyList<string> roots)
{
    const int Shown = 300;
    static readonly EnumerationOptions all = new() { IgnoreInaccessible = true, AttributesToSkip = 0 };
    static readonly StringComparer same = StringComparer.OrdinalIgnoreCase;
    readonly Dictionary<string, (long Bytes, int Files)> sizes = new(same);
    readonly Lock gate = new();

    public void Scan(CancellationToken stop)
    {
        foreach (var r in roots)
            if (Directory.Exists(r)) Add(new DirectoryInfo(r), [], stop);
            else if (FileSize(r) is { } n) lock (gate) sizes[r] = (n, 1);
    }

    /// Every file is added to all folders above it, so the numbers are right at any moment, only not complete yet.
    void Add(DirectoryInfo d, List<string> above, CancellationToken stop)
    {
        stop.ThrowIfCancellationRequested();
        List<string> chain = [.. above, d.FullName];
        long bytes = 0; var files = 0; var below = new List<DirectoryInfo>();
        try
        {
            foreach (var x in d.EnumerateFileSystemInfos("*", all))
                if (x is DirectoryInfo s) { if (!s.Attributes.HasFlag(FileAttributes.ReparsePoint)) below.Add(s); }
                else if (x is FileInfo f) { files++; try { bytes += f.Length; } catch (IOException) { } }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
        lock (gate) foreach (var c in chain) { var (b, n) = sizes.GetValueOrDefault(c); sizes[c] = (b + bytes, n + files); }
        foreach (var s in below) Add(s, chain, stop);
    }

    // hiberfil.sys and pagefile.sys are locked, but the folder they are in still tells their size.
    static long? FileSize(string path)
    {
        try { return new DirectoryInfo(Path.GetDirectoryName(path)!).EnumerateFiles(Path.GetFileName(path), all).FirstOrDefault()?.Length; }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or ArgumentException) { return null; }
    }

    /// Null for anything outside the places this was made for.
    public FolderView? Open(string? dir)
    {
        lock (gate)
        {
            if (dir == null)
            {
                var top = roots.Where(sizes.ContainsKey).Select(r => new FolderRow(r, sizes[r].Bytes, sizes[r].Files, Directory.Exists(r))).OrderByDescending(r => r.Bytes).ToList();
                return new(null, [], top.Sum(r => r.Bytes), top.Sum(r => r.Files), top, 0);
            }
            if (!sizes.TryGetValue(dir, out var me) || !Directory.Exists(dir)) return null; // only folders the scan itself went through
            var up = new List<string>();
            for (var p = Path.GetDirectoryName(dir); p != null && sizes.ContainsKey(p); p = Path.GetDirectoryName(p)) up.Insert(0, p);
            var rows = new List<FolderRow>();
            try
            {
                foreach (var x in new DirectoryInfo(dir).EnumerateFileSystemInfos("*", all))
                    if (x is FileInfo f) { try { rows.Add(new(f.FullName, f.Length, 1, false)); } catch (IOException) { } }
                    else if (sizes.TryGetValue(x.FullName, out var s)) rows.Add(new(x.FullName, s.Bytes, s.Files, true));
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
            rows = [.. rows.OrderByDescending(r => r.Bytes)];
            var show = rows.Where((r, i) => r.Folder || i < Shown).ToList();
            return new(dir, up, me.Bytes, me.Files, show, rows.Count - show.Count);
        }
    }
}

public static partial class WindowsNames
{
    static readonly Dictionary<string, (string Name, string Note)> known = new(StringComparer.OrdinalIgnoreCase)
    {
        ["Microsoft.WindowsCalculator"] = ("Calculator", "Sums and converting units"), ["Microsoft.WindowsCamera"] = ("Camera", "Takes photos and videos with your webcam"), ["Microsoft.WindowsAlarms"] = ("Clock", "Alarms, timers and a stopwatch"),
        ["Microsoft.WindowsStore"] = ("Microsoft Store", "Installs and updates apps"), ["Microsoft.StorePurchaseApp"] = ("Store purchases", "Payments in the Microsoft Store"), ["Microsoft.WindowsNotepad"] = ("Notepad", "Plain text files"), ["Microsoft.Paint"] = ("Paint", "Drawing and simple picture edits"),
        ["Microsoft.Windows.Photos"] = ("Photos", "Shows your pictures and videos"), ["Microsoft.ScreenSketch"] = ("Snipping Tool", "Screenshots and screen recordings"), ["Microsoft.WindowsTerminal"] = ("Terminal", "Command lines"), ["Microsoft.WindowsSoundRecorder"] = ("Sound Recorder", "Records your microphone"),
        ["Microsoft.ZuneMusic"] = ("Media Player", "Plays music and videos"), ["Microsoft.ZuneVideo"] = ("Films & TV", "Plays videos"), ["Microsoft.BingWeather"] = ("Weather", "The forecast"), ["Microsoft.BingNews"] = ("News", "News articles"), ["Microsoft.BingSearch"] = ("Bing search", "Web results in Windows search"),
        ["Microsoft.MicrosoftStickyNotes"] = ("Sticky Notes", "Notes on your desktop"), ["Microsoft.Todos"] = ("Microsoft To Do", "Lists and reminders"), ["Microsoft.YourPhone"] = ("Phone Link", "Connects your phone to this PC"), ["Microsoft.GetHelp"] = ("Get Help", "Microsoft support"), ["Microsoft.WindowsFeedbackHub"] = ("Feedback Hub", "Sends feedback to Microsoft"),
        ["Microsoft.MicrosoftSolitaireCollection"] = ("Solitaire", "Card games"), ["Microsoft.GamingApp"] = ("Xbox", "Xbox and Game Pass games"), ["Microsoft.XboxGamingOverlay"] = ("Game Bar", "Recording and volume while you play"), ["Microsoft.XboxIdentityProvider"] = ("Xbox sign-in", "Signs you in to Xbox games"), ["Microsoft.OutlookForWindows"] = ("Outlook", "Mail and calendar"),
        ["Microsoft.WindowsMaps"] = ("Maps", "Maps and directions"), ["Microsoft.People"] = ("People", "Your contacts"), ["MSTeams"] = ("Microsoft Teams", "Chat and calls"), ["Clipchamp.Clipchamp"] = ("Clipchamp", "Edits videos"), ["Microsoft.Copilot"] = ("Copilot", "Microsoft's AI assistant"), ["MicrosoftWindows.Client.WebExperience"] = ("Widgets", "News and weather from the taskbar"),
        ["Microsoft.DesktopAppInstaller"] = ("App Installer", "Installs apps from a file, and winget"), ["Microsoft.SecHealthUI"] = ("Windows Security", "Shows how the PC is protected"), ["Microsoft.Windows.StartMenuExperienceHost"] = ("Start menu", "The Start menu itself"), ["Microsoft.Windows.ShellExperienceHost"] = ("Windows desktop parts", "Parts of the taskbar and notifications"),
        ["windows.immersivecontrolpanel"] = ("Settings", "Windows Settings"), ["Microsoft.Windows.Search"] = ("Search", "Searching from the taskbar"), ["MicrosoftWindows.Client.CBS"] = ("Windows desktop parts, newer", "Parts of the taskbar, Start and search"), ["Microsoft.LockApp"] = ("Lock screen", "What you see before you sign in"), ["Microsoft.MicrosoftEdge.Stable"] = ("Microsoft Edge", "Web browser"),
        ["Microsoft.AAD.BrokerPlugin"] = ("Work or school sign-in", "Signs in to work and school accounts"), ["Microsoft.AccountsControl"] = ("Accounts", "Choosing which account to use"), ["Microsoft.CredDialogHost"] = ("Password windows", "Asks for your PIN or password"), ["Microsoft.HEIFImageExtension"] = ("HEIF pictures", "Opens photos from iPhones"), ["Microsoft.HEVCVideoExtension"] = ("HEVC videos", "Plays newer video files"),
        ["Microsoft.WebpImageExtension"] = ("WebP pictures", "Opens WebP pictures"), ["Microsoft.VP9VideoExtensions"] = ("VP9 videos", "Plays web videos"), ["Microsoft.AV1VideoExtension"] = ("AV1 videos", "Plays newer web videos"), ["Microsoft.Windows.NarratorQuickStart"] = ("Narrator start", "Explains the screen reader"), ["Microsoft.Windows.PeopleExperienceHost"] = ("People on the taskbar", ""),
    };
    [GeneratedRegex(@"(?<=[a-z])(?=[A-Z])|[._-]+")] private static partial Regex Words();
    [GeneratedRegex("^\\s*(?:\"(?<e>[^\"]+)\"|(?<e>.+?\\.exe)(?=\\s|$))", RegexOptions.IgnoreCase)] private static partial Regex Program();
    /// The program that a service's command starts.
    public static string Exe(string command) => Program().Match(command) is { Success: true } m ? m.Groups["e"].Value : command.Trim();

    /// What a scheduled task says it is for, and whether it is on.
    public static (string Note, bool On) Task(string xml)
    {
        try
        {
            var t = XDocument.Parse(xml).Root!;
            XElement? In(XElement? e, string name) => e?.Elements().FirstOrDefault(x => x.Name.LocalName == name);
            return (In(In(t, "RegistrationInfo"), "Description")?.Value.Trim() ?? "", In(In(t, "Settings"), "Enabled")?.Value.Trim() is not ("false" or "0"));
        }
        catch (System.Xml.XmlException) { return ("", true); }
    }

    /// The name on the Start menu and what the app is for, or the technical name made readable.
    public static (string Name, string Note) App(string id) => known.TryGetValue(id, out var k) ? k
        : (string.Join(' ', Words().Replace(id.StartsWith("Microsoft.Windows.") ? id[18..] : id.StartsWith("Microsoft.") ? id[10..] : id, " ").Split(' ', StringSplitOptions.RemoveEmptyEntries)), "");
}

/// What Windows' own file check (sfc /verifyonly) wrote in its log.
public static partial class SfcLog
{
    [GeneratedRegex("\\]\"(?<n>[^\"]+)\"")] private static partial Regex Quoted();
    [GeneratedRegex(@"(\d{1,3})\s*%")] private static partial Regex Number();
    public static int? Percent(string line) => Number().Match(line) is { Success: true } m ? int.Parse(m.Groups[1].Value) : null;
    [GeneratedRegex(@"^Repair\w+ (?:corrupted )?file (?<n>.+?) from |^Cannot verify component files for (?<n>[^,]+)")] private static partial Regex Plain();
    static readonly string[] routine = ["Verifying ", "Verify complete", "Beginning Verify"];
    public static (bool Finished, List<string> Damaged) Read(string log)
    {
        var (finished, damaged) = (false, new List<string>());
        foreach (var line in log.Split('\n').Where(l => l.Contains("[SR]")))
        {
            var note = line[(line.IndexOf("[SR]") + 4)..].Trim();
            finished |= note.StartsWith("Verify complete");
            // Everything else is about a file that is not right, also in words this doesn't know: better a strange line than a wrong "all good".
            if (routine.Any(note.StartsWith)) continue;
            var names = Quoted().Matches(note).Select(m => m.Groups["n"].Value).ToList();
            var what = names.Count > 0 ? string.Join('\\', names) : Plain().Match(note) is { Success: true } m ? m.Groups["n"].Value : note;
            what = what.Replace(@"\??\", "").Replace(@"??\", "").Replace(@"\\", @"\");
            if (!damaged.Contains(what)) damaged.Add(what);
        }
        return (finished, damaged);
    }
}

public enum Verdict { Good, Changed, Unknown, Unsigned }

public static partial class Signature
{
    /// Windows keeps most of its signatures in separate lists. A Windows file that was changed is then not on any list, so it looks unsigned.
    /// Developer tools add a few such files too, so it is Unknown and not Changed.
    public static Verdict Judge(string status, bool windowsFile, bool saysMicrosoft) => status switch { "Valid" => Verdict.Good, "HashMismatch" => Verdict.Changed, "NotSigned" when windowsFile && saysMicrosoft => Verdict.Unknown, _ => Verdict.Unsigned };

    [GeneratedRegex(@"^\s*Threat\s+:|found [1-9]\d* threats", RegexOptions.IgnoreCase | RegexOptions.Multiline)] private static partial Regex Found();
    /// True for a threat, false for none, null when Defender could not scan: it answers 2 for both a threat and an error.
    public static bool? Threat(int code, string output) => Found().IsMatch(output) ? true : code == 0 ? false : null;
}
