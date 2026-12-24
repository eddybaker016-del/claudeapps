using System.Collections.Concurrent;
using System.Runtime.InteropServices;
using Footprint.Core;
using Microsoft.Diagnostics.Tracing;
using Microsoft.Diagnostics.Tracing.Session;

namespace Footprint.Windows;

/// Counts how many bytes each program sends and receives over the internet, leaving out the home network. A session of its own, so heavy traffic can't push out file events.
sealed class NetWatcher : IDisposable
{
    static readonly HashSet<int> transfers = [10, 11, 26, 27, 42, 43, 58, 59]; // TCP and UDP, sent and received, IPv4 and IPv6
    readonly TraceEventSession session = new("Footprint-Network") { BufferSizeMB = 32, StopOnDispose = true };
    readonly ConcurrentDictionary<int, long> bytes = [];
    readonly ConcurrentDictionary<int, string> names = [];
    readonly Store store;
    DateTime saved = DateTime.UtcNow;

    /// Null when Windows refuses: watching installs matters more.
    public static NetWatcher? Start(Store s) { try { return new(s); } catch (Exception e) when (e is COMException or UnauthorizedAccessException or InvalidOperationException) { return null; } }

    NetWatcher(Store s)
    {
        store = s;
        session.Source.Dynamic.All += e => { try { Count(e); } catch (Exception) { } }; // one odd event must not end the counting
        session.EnableProvider("Microsoft-Windows-Kernel-Network", TraceEventLevel.Informational, 0x30);
        new Thread(() => { try { session.Source.Process(); } catch (Exception) { } }) { IsBackground = true, Name = "network" }.Start();
    }

    void Count(TraceEvent e)
    {
        if (!transfers.Contains((int)e.ID)) return;
        // Between two ends, one is this PC. Only count when neither end is a neighbour, or the other end is out there.
        if (Rules.LocalAddress(e.PayloadByName("daddr")) && Rules.LocalAddress(e.PayloadByName("saddr"))) return;
        int pid = Convert.ToInt32(e.PayloadByName("PID")), size = Convert.ToInt32(e.PayloadByName("size"));
        if (!names.ContainsKey(pid) && Watcher.Ask(pid) is { } exe) names[pid] = exe;
        bytes.AddOrUpdate(pid, size, (_, b) => b + size);
    }

    public void Save(DateTime now)
    {
        if (now - saved < TimeSpan.FromSeconds(30)) return;
        saved = now;
        foreach (var pid in bytes.Keys) if (bytes.TryRemove(pid, out var b) && names.TryGetValue(pid, out var exe)) store.AddTraffic(exe, now.ToLocalTime(), b);
        names.Clear(); // process numbers are reused
    }

    public void Dispose() => session.Dispose();
}
