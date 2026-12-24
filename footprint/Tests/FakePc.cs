using Footprint.Core;

/// A pretend PC. Files are only names here; RemoverTests use real ones.
class FakePc : IPc
{
    public HashSet<string> Files = new(StringComparer.OrdinalIgnoreCase), Folders = new(StringComparer.OrdinalIgnoreCase), NoDrive = new(StringComparer.OrdinalIgnoreCase);
    public Dictionary<string, string> Text = new(StringComparer.OrdinalIgnoreCase), Product = new(StringComparer.OrdinalIgnoreCase);
    public Dictionary<string, DateTime> Made = new(StringComparer.OrdinalIgnoreCase);
    public List<Thing> New = [];
    public HashSet<string> Things = new(StringComparer.OrdinalIgnoreCase);
    public List<UninstallEntry> Entries = [];
    public List<string> Manifests = [], Kept = [];

    public bool FileExists(string p) => Files.Contains(p);
    public bool DriveReady(string p) => !NoDrive.Contains(p[..2]);
    public bool FolderExists(string p) => Folders.Contains(p);
    public IEnumerable<string> FilesUnder(string f) => Files.Where(x => WinPath.IsUnder(x, f)).ToList();
    public DateTime? CreatedUtc(string p) => Made.TryGetValue(p, out var d) ? d : null;
    public string? ReadText(string p) => Text.GetValueOrDefault(p);
    public IEnumerable<string> SteamManifests(string f) => Manifests;
    public bool Exists(Item x) => Things.Contains(x.Path);
    public IReadOnlyList<Thing> NewSince() => New;
    public void Rebase() => New = [];
    public IReadOnlyList<UninstallEntry> UninstallEntries() => Entries;
    public string? ProductName(string exe) => Product.GetValueOrDefault(exe);
    public string? KeepInstaller(string exe, int pid) { Kept.Add(exe); return @"D:\Installers\" + (exe.EndsWith("msiexec.exe") ? "tool-1.2.msi" : WinPath.Name(exe)); }
    public bool InDownloads(string p) => WinPath.IsUnder(p, @"C:\Users\E\Downloads");
}

/// Engine, store and pretend PC, with Explorer and the service manager running.
abstract class Bench
{
    public const string Dl = @"C:\Users\E\Downloads\";
    public readonly DateTime T = new(2026, 12, 22, 12, 0, 0, DateTimeKind.Utc);
    public readonly FakePc Pc = new();
    public readonly Store Store = new(":memory:");
    public readonly Engine E;
    public readonly List<string> Notices = [];
    protected Bench()
    {
        E = new(Store, Pc);
        E.Notice += Notices.Add;
        E.Seed(1, 0, @"C:\Windows\explorer.exe");
        E.Seed(2, 0, @"C:\Windows\System32\services.exe");
    }
    public DateTime At(double s) => T.AddSeconds(s);
    public void Make(int pid, string p, double s = 1) { Pc.Files.Add(p); Pc.Made.TryAdd(p, At(s)); E.Created(pid, p, At(s)); }
    public static string Key(string n) => @"HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall\" + n;
    public void Add(ItemKind k, string path, string text = "", double? at = null) { Pc.New.Add(new(k, path, text, at is { } a ? At(a) : null)); Pc.Things.Add(path); }
    public void Entry(string key, string name, string folder = "", string cmd = "", double? at = null) { Pc.Entries.Add(new(Key(key), name, folder, cmd)); Add(ItemKind.Registry, Key(key), $"{name}\n{folder}\n{cmd}", at); }
    /// A complete, ordinary install.
    public TrackedProgram Install(string name, string folder, double s = 0, params string[] files)
    {
        var pid = 100 + (int)s;
        E.Started(pid, 1, $"{Dl}{name}-setup.exe", At(s));
        foreach (var f in files) Make(pid, f, s + 1);
        Entry(name, name, folder);
        E.Stopped(pid, At(s + 2));
        E.Tick(At(s + 20));
        return Named(name);
    }
    public TrackedProgram Named(string n) => Store.Programs().Single(p => p.Name == n);
    public List<Item> Of(string n) => Store.Items(Named(n).Id);
    public Item? One(string path) => Store.Find(path).Select(x => x.Item).SingleOrDefault();
}
