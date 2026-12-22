using System.Collections.Concurrent;
using System.Management;
using System.Runtime.InteropServices;
using Footprint.Core;
using Microsoft.Diagnostics.Tracing;
using Microsoft.Diagnostics.Tracing.Session;

namespace Footprint.Windows;

/// Listens to Windows' own event log of file and process activity (ETW) and feeds the engine.
public sealed class Watcher(Store store, Func<string?> installers) : IDisposable
{
    const string FileProvider = "Microsoft-Windows-Kernel-File", ProcessProvider = "Microsoft-Windows-Kernel-Process";
    const ulong CreateNewFile = 0x1000, DeletePath = 0x400, RenamePath = 0x800, Processes = 0x10;
    const int Created = 30, Deleted = 26, Renamed = 27, Started = 1, Stopped = 2;

    readonly BlockingCollection<Action<Engine>> queue = [];
    readonly List<(string Device, string Drive)> drives = Drives();
    readonly TraceEventSession session = new("Footprint-Files") { BufferSizeMB = 256, StopOnDispose = true };
    public static bool Verbose { get; set; }
    public event Action<string>? Notice;

    public void Run(CancellationToken stop)
    {
        var probe = new WindowsProbe(installers);
        var engine = new Engine(store, probe) { SteamManifests = WindowsProbe.SteamManifests, Installers = installers };
        engine.Notice += m => Notice?.Invoke(m);
        probe.Rebase();
        session.Source.Dynamic.All += Handle;
        session.EnableProvider(FileProvider, TraceEventLevel.Informational, CreateNewFile | DeletePath | RenamePath);
        session.EnableProvider(ProcessProvider, TraceEventLevel.Informational, Processes);
        foreach (var (pid, parent, exe) in Running()) engine.Seed(pid, parent, exe);
        var reader = new Thread(() => session.Source.Process()) { IsBackground = true, Name = "events" };
        reader.Start();
        Notice?.Invoke("Watching");
        using var net = new NetWatcher(store);
        var (lost, based, ticked) = (0, DateTime.UtcNow, DateTime.UtcNow);
        while (!stop.IsCancellationRequested)
        {
            if (queue.TryTake(out var a, 500)) a(engine);
            if (DateTime.UtcNow - ticked < TimeSpan.FromSeconds(1)) continue;
            ticked = DateTime.UtcNow;
            if (session.EventsLost > lost) { lost = session.EventsLost; engine.EventsLost(); Notice?.Invoke($"Windows dropped {lost} events"); }
            // An event is worked on before time moves on, so a busy moment can't close an install early.
            if (queue.Count == 0) engine.Tick(ticked);
            net.Save(ticked);
            // Running programs add keys too. A regular new baseline keeps those out of the next install.
            if (!engine.Busy && ticked - based > TimeSpan.FromMinutes(30)) { probe.Rebase(); based = ticked; }
        }
    }

    void Handle(TraceEvent e)
    {
        var (pid, t) = (e.ProcessID, e.TimeStamp.ToUniversalTime());
        if (e.ProviderName == ProcessProvider)
        {
            if ((int)e.ID == Started)
            {
                int id = Convert.ToInt32(e.PayloadByName("ProcessID")), parent = Convert.ToInt32(e.PayloadByName("ParentProcessID"));
                var exe = Dos(e.PayloadByName("ImageName") as string) ?? Dos(DevicePath(e.EventData())) ?? Ask(id);
                if (Verbose) Console.WriteLine($"  start {id} <- {parent} {exe ?? $"no path: v{e.Version} {string.Join(',', e.PayloadNames)} {Convert.ToHexString(e.EventData())}"}");
                if (exe != null) queue.Add(x => x.Started(id, parent, exe, t));
            }
            else if ((int)e.ID == Stopped) { var id = Convert.ToInt32(e.PayloadByName("ProcessID")); queue.Add(x => x.Stopped(id, t)); }
            return;
        }
        if (e.ProviderName != FileProvider || pid == Environment.ProcessId || (int)e.ID is not (Created or Deleted or Renamed)) return;
        var path = Dos((e.PayloadByName("FileName") ?? e.PayloadByName("FilePath")) as string);
        if (path == null) return;
        if (Verbose) Console.WriteLine($"  {(int)e.ID} {pid} {path}");
        switch ((int)e.ID)
        {
            case Created: queue.Add(x => x.Created(pid, path, t)); break;
            case Renamed: queue.Add(x => x.Renamed(pid, path, t)); break;
            case Deleted: queue.Add(x => x.Deleted(path)); break;
        }
    }

    /// The program path sits after a variable-length security label, which the event library misreads. So look for it in the raw bytes.
    static string? DevicePath(byte[] data)
    {
        var at = data.AsSpan().IndexOf(System.Text.Encoding.Unicode.GetBytes(@"\Device\"));
        if (at < 0) return null;
        var end = at;
        while (end + 1 < data.Length && (data[end] | data[end + 1]) != 0) end += 2;
        return System.Text.Encoding.Unicode.GetString(data, at, end - at);
    }

    /// Asks Windows directly. Only works while the process is still running.
    internal static string? Ask(int pid)
    {
        const int limitedInformation = 0x1000;
        var h = OpenProcess(limitedInformation, false, pid);
        if (h == 0) return null;
        try { var b = new char[32768]; var n = b.Length; return QueryFullProcessImageName(h, 0, b, ref n) ? new string(b, 0, n) : null; }
        finally { CloseHandle(h); }
    }

    [DllImport("kernel32.dll")] static extern nint OpenProcess(int access, bool inherit, int pid);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(nint h);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, EntryPoint = "QueryFullProcessImageNameW")]
    static extern bool QueryFullProcessImageName(nint h, int flags, [Out] char[] name, ref int size);

    /// \Device\HarddiskVolume3\x to C:\x
    string? Dos(string? p)
    {
        if (string.IsNullOrEmpty(p)) return null;
        if (p.StartsWith(@"\??\")) return p[4..];
        foreach (var (dev, drive) in drives) if (p.StartsWith(dev + "\\", StringComparison.OrdinalIgnoreCase)) return drive + p[dev.Length..];
        return p.Length > 2 && p[1] == ':' ? p : null;
    }

    static List<(string, string)> Drives()
    {
        var l = new List<(string, string)>();
        var b = new char[1024];
        foreach (var d in DriveInfo.GetDrives())
        {
            var n = d.Name.TrimEnd('\\');
            if (QueryDosDevice(n, b, b.Length) > 0) l.Add((new string(b, 0, Array.IndexOf(b, '\0')), n));
        }
        return l;
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, EntryPoint = "QueryDosDeviceW")]
    static extern int QueryDosDevice(string name, [Out] char[] target, int max);

    static IEnumerable<(int, int, string)> Running()
    {
        using var q = new ManagementObjectSearcher("SELECT ProcessId,ParentProcessId,ExecutablePath,Name FROM Win32_Process");
        foreach (var o in q.Get()) yield return (Convert.ToInt32(o["ProcessId"]), Convert.ToInt32(o["ParentProcessId"]), o["ExecutablePath"] as string ?? @"C:\Windows\System32\" + o["Name"]);
    }

    public void Dispose() => session.Dispose();
}
