using System.Collections.Concurrent;
using System.Management;
using System.Runtime.InteropServices;
using Footprint.Core;
using Microsoft.Diagnostics.Tracing;
using Microsoft.Diagnostics.Tracing.Session;

namespace Footprint.Windows;

/// Listens to Windows' own event log of file and process activity (ETW) and feeds the engine. Starts again by itself after a problem.
/// Installers: the folder with saved setups, so one started from there is recognised. KeepIn: the same, or null when new ones should not be saved.
public sealed class Watcher(Store store, Func<string> installers, Func<string?> keepIn)
{
    const string FileProvider = "Microsoft-Windows-Kernel-File", ProcessProvider = "Microsoft-Windows-Kernel-Process";
    const ulong CreateNewFile = 0x1000, DeletePath = 0x400, RenamePath = 0x800, Processes = 0x10;
    const int Created = 30, Deleted = 26, Renamed = 27, Started = 1, Stopped = 2;
    static readonly TimeSpan compare = TimeSpan.FromMinutes(30);

    List<(string Device, string Drive)> drives = Drives();
    DateTime drivesRead;
    BlockingCollection<Action<Engine>> queue = [];
    WindowsPc? pc;
    int count; // events handled, for the log

    public static bool Verbose { get; set; }
    public event Action<string>? Notice;
    public event Action<string>? Downloaded;
    public event Action<string>? Placed;
    /// Null while watching, otherwise why not.
    public event Action<string?>? State;

    public void Run(CancellationToken stop)
    {
        // Two listeners would take the events away from each other.
        using var only = new Mutex(false, @"Global\Footprint-Watching");
        var told = false;
        while (true)
        {
            try { if (only.WaitOne(1000)) break; } catch (AbandonedMutexException) { break; }
            if (stop.IsCancellationRequested) return;
            if (!told) { told = true; State?.Invoke("Another Footprint is already watching"); }
        }
        try
        {
            for (var wait = 5; !stop.IsCancellationRequested; wait = Math.Min(wait * 2, 300))
            {
                var began = DateTime.UtcNow;
                try { Watch(stop); }
                catch (Exception e) when (!stop.IsCancellationRequested) { State?.Invoke(e.Message); }
                if (DateTime.UtcNow - began > TimeSpan.FromMinutes(10)) wait = 5;
                stop.WaitHandle.WaitOne(TimeSpan.FromSeconds(wait));
            }
        }
        finally { only.ReleaseMutex(); }
    }

    void Watch(CancellationToken stop)
    {
        queue = [];
        var pc = this.pc = new WindowsPc(store, keepIn);
        var engine = new Engine(store, pc) { Installers = installers };
        engine.Notice += m => Notice?.Invoke(m);
        engine.Downloaded += f => Downloaded?.Invoke(f);
        engine.Placed += f => Placed?.Invoke(f);
        pc.Rebase();
        using var session = new TraceEventSession("Footprint-Files") { BufferSizeMB = 128, StopOnDispose = true };
        session.Source.Dynamic.All += e => { try { Handle(e); } catch (Exception x) { if (Verbose) Console.WriteLine("  unreadable event: " + x.Message); } };
        session.EnableProvider(FileProvider, TraceEventLevel.Informational, CreateNewFile | DeletePath | RenamePath);
        session.EnableProvider(ProcessProvider, TraceEventLevel.Informational, Processes);
        foreach (var (pid, parent, exe) in Running()) engine.Seed(pid, parent, exe);
        var ended = false;
        new Thread(() => { try { session.Source.Process(); } catch (Exception) { } ended = true; }) { IsBackground = true, Name = "events" }.Start();
        State?.Invoke(null);
        Notice?.Invoke("Watching");
        using var net = NetWatcher.Start(store);
        Try(() => engine.Prune(DateTime.UtcNow));

        var (lost, compared, ticked) = (0, DateTime.UtcNow, DateTime.UtcNow);
        try
        {
            while (!stop.IsCancellationRequested)
            {
                if (ended) throw new InvalidOperationException("Windows stopped sending events");
                if (queue.TryTake(out var a, 500)) { Try(() => a(engine)); count++; }
                if (DateTime.UtcNow - ticked < TimeSpan.FromSeconds(1)) continue;
                ticked = DateTime.UtcNow;
                if (session.EventsLost > lost) { lost = session.EventsLost; Try(() => engine.EventsLost(ticked)); Notice?.Invoke($"Windows dropped {lost} events"); }
                // Events are worked on before time moves on, so a busy moment can't close an install early.
                if (queue.Count == 0) Try(() => engine.Tick(ticked));
                Try(() => net?.Save(ticked));
                if (!engine.Busy && queue.Count == 0 && ticked - compared > compare) { Try(() => engine.Prune(ticked)); Try(() => engine.Background(ticked)); compared = DateTime.UtcNow; }
            }
        }
        catch { Try(() => engine.EventsLost(DateTime.UtcNow)); throw; }
        // Also after a problem: what was seen of an install that is still going is saved.
        finally
        {
            for (var n = queue.Count; n > 0 && queue.TryTake(out var a); n--) Try(() => a(engine));
            Try(() => engine.Close(DateTime.UtcNow));
        }
    }

    /// One odd event must not end the watching.
    void Try(Action a)
    {
        try { a(); }
        catch (Exception e) { Notice?.Invoke("Skipped one thing: " + e.Message); }
    }

    void Handle(TraceEvent e)
    {
        var (pid, t, id) = (e.ProcessID, e.TimeStamp.ToUniversalTime(), (int)e.ID);
        if (e.ProviderName == ProcessProvider)
        {
            if (id == Started)
            {
                int child = Convert.ToInt32(e.PayloadByName("ProcessID")), parent = Convert.ToInt32(e.PayloadByName("ParentProcessID"));
                var exe = Dos(e.PayloadByName("ImageName") as string) ?? Dos(DevicePath(e.EventData())) ?? Ask(child);
                if (Verbose) Console.WriteLine($"  start {child} <- {parent} {exe ?? $"no path: v{e.Version} {string.Join(',', e.PayloadNames)}"}");
                if (exe != null && Rules.IsMsi(exe)) pc?.RememberCommand(child);
                if (exe != null) queue.Add(x => x.Started(child, parent, exe, t));
            }
            else if (id == Stopped) { var gone = Convert.ToInt32(e.PayloadByName("ProcessID")); queue.Add(x => x.Stopped(gone, t)); }
            return;
        }
        if (e.ProviderName != FileProvider || pid == Environment.ProcessId || id is not (Created or Deleted or Renamed)) return;
        if (Dos((e.PayloadByName("FileName") ?? e.PayloadByName("FilePath")) as string) is not { } path) return;
        if (Verbose) Console.WriteLine($"  {id} {pid} {path}");
        queue.Add(id switch { Created => x => x.Created(pid, path, t), Renamed => x => x.Renamed(pid, path, t), _ => x => x.Deleted(path) });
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

    /// \Device\HarddiskVolume3\x to C:\x
    string? Dos(string? p)
    {
        if (string.IsNullOrEmpty(p)) return null;
        if (p.StartsWith(@"\??\")) return p[4..];
        if (p.Length > 2 && p[1] == ':') return p;
        for (var again = false; ; again = true)
        {
            foreach (var (dev, drive) in drives) if (p.StartsWith(dev + "\\", StringComparison.OrdinalIgnoreCase)) return drive + p[dev.Length..];
            // Perhaps a drive that was plugged in later.
            if (again || !p.StartsWith(@"\Device\HarddiskVolume") || DateTime.UtcNow - drivesRead < TimeSpan.FromSeconds(10)) return null;
            (drives, drivesRead) = (Drives(), DateTime.UtcNow);
        }
    }

    static List<(string, string)> Drives()
    {
        var l = new List<(string, string)>();
        var b = new char[1024];
        foreach (var d in Environment.GetLogicalDrives().Select(d => d.TrimEnd('\\')))
            if (QueryDosDevice(d, b, b.Length) > 0) l.Add((new string(b, 0, Array.IndexOf(b, '\0')), d));
        return l;
    }

    static List<(int, int, string)> Running()
    {
        using var q = new ManagementObjectSearcher("SELECT ProcessId,ParentProcessId,ExecutablePath,Name FROM Win32_Process");
        return [.. q.Get().Cast<ManagementBaseObject>().Select(o => (Convert.ToInt32(o["ProcessId"]), Convert.ToInt32(o["ParentProcessId"]), o["ExecutablePath"] as string ?? @"C:\Windows\System32\" + o["Name"]))];
    }

    [DllImport("kernel32.dll")] static extern nint OpenProcess(int access, bool inherit, int pid);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(nint h);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, EntryPoint = "QueryFullProcessImageNameW")]
    static extern bool QueryFullProcessImageName(nint h, int flags, [Out] char[] name, ref int size);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, EntryPoint = "QueryDosDeviceW")]
    static extern int QueryDosDevice(string name, [Out] char[] target, int max);
}
