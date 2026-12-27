using System.Management;
using System.Runtime.InteropServices;
using Footprint.Core;
using Microsoft.Win32;

namespace Footprint.Windows;

public sealed record Meter(string Name, int Now, string Note, int[] Past);

/// The computer itself: its parts, its Windows, and how busy it is.
public static class Hardware
{
    static readonly Lazy<List<Part>> parts = new(() => [.. Read()]);
    /// The parts don't change while the PC is on.
    public static List<Part> Parts => parts.Value;

    public static string Windows() => Tool.Ask("SELECT Caption FROM Win32_OperatingSystem").FirstOrDefault()?.Text("Caption").Replace("Microsoft ", "") is { Length: > 0 } n && Registry.GetValue(@"HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\Windows NT\CurrentVersion", "DisplayVersion", "") is string { Length: > 0 } v ? $"{n}, {v}" : "Windows";
    public static string Up()
    {
        var t = TimeSpan.FromMilliseconds(Environment.TickCount64);
        static string N(int n, string w) => $"{n} {w}{(n == 1 ? "" : "s")}";
        return t.TotalHours < 1 ? N(t.Minutes, "minute") : t.TotalDays < 1 ? N(t.Hours, "hour") : N((int)t.TotalDays, "day") + (t.Hours > 0 ? " and " + N(t.Hours, "hour") : "");
    }

    // ---- parts

    static string Nice(string s) => string.Join(' ', s.Replace("(R)", "").Replace("(TM)", "").Replace("(tm)", "").Split(' ', StringSplitOptions.RemoveEmptyEntries));
    static string GB(long b) => b >= 1L << 30 ? $"{Math.Round(b / (double)(1L << 30))} GB" : $"{b >> 20} MB";

    static IEnumerable<Part> Read()
    {
        var drivers = Tool.Ask("SELECT DeviceID, DriverVersion, DriverDate FROM Win32_PnPSignedDriver").GroupBy(o => o.Text("DeviceID").ToUpperInvariant()).ToDictionary(g => g.Key, g => g.First());
        Part Driven(string what, string name, string note, string device)
        {
            var d = drivers.GetValueOrDefault(device.ToUpperInvariant());
            var maker = new[] { "NVIDIA", "AMD", "Intel" }.FirstOrDefault(m => name.Contains(m, StringComparison.OrdinalIgnoreCase)) ?? "";
            return new(what, Nice(name), note, d?.Text("DriverVersion") ?? "", d?.Text("DriverDate") is { Length: > 8 } t ? ManagementDateTimeConverter.ToDateTime(t).ToUniversalTime().Date : null, maker, Ids(device));
        }

        foreach (var o in Tool.Ask("SELECT Name, PNPDeviceID, DriverVersion FROM Win32_VideoController").Where(o => o.Text("PNPDeviceID").StartsWith("PCI\\")))
            yield return Driven("Graphics card", o.Text("Name"), VideoMemory(o.Text("Name")) is > 0 and var b ? GB(b) : "", o.Text("PNPDeviceID"));
        foreach (var o in Tool.Ask("SELECT Name, NumberOfCores, NumberOfLogicalProcessors FROM Win32_Processor")) yield return Plain("Processor", o.Text("Name"), $"{o.Number("NumberOfCores")} cores, {o.Number("NumberOfLogicalProcessors")} threads");

        var sticks = Tool.Ask("SELECT Capacity, SMBIOSMemoryType, ConfiguredClockSpeed FROM Win32_PhysicalMemory");
        if (sticks.Count > 0)
        {
            var places = Tool.Ask("SELECT MemoryDevices FROM Win32_PhysicalMemoryArray").Sum(o => o.Number("MemoryDevices")) - sticks.Count;
            var kind = sticks[0].Number("SMBIOSMemoryType") switch { 24 => " DDR3", 26 => " DDR4", 34 => " DDR5", 30 => " LPDDR4", 35 => " LPDDR5", _ => "" };
            var each = sticks.Select(s => s.Number("Capacity")).Distinct().ToList();
            var speed = sticks[0].Number("ConfiguredClockSpeed");
            yield return Plain("Memory", GB(sticks.Sum(s => s.Number("Capacity"))) + kind, $"{sticks.Count} stick{(sticks.Count == 1 ? "" : "s")}{(each.Count == 1 ? " of " + GB(each[0]) : "")}{(speed > 0 ? $" at {speed} MHz" : "")}{(places > 0 ? $", {places} place{(places == 1 ? "" : "s")} free" : "")}");
        }
        foreach (var o in Tool.Ask("SELECT Manufacturer, Product FROM Win32_BaseBoard"))
        {
            var bios = Tool.Ask("SELECT SMBIOSBIOSVersion, ReleaseDate FROM Win32_BIOS").FirstOrDefault();
            var from = bios?.Text("ReleaseDate") is { Length: > 8 } t ? " from " + ManagementDateTimeConverter.ToDateTime(t).ToString("MMM yyyy", System.Globalization.CultureInfo.InvariantCulture) : "";
            yield return Plain("Motherboard", $"{o.Text("Manufacturer")} {o.Text("Product")}", bios == null ? "" : $"BIOS {bios.Text("SMBIOSBIOSVersion")}{from}. BIOS updates come from its maker.");
        }
        foreach (var o in Tool.Ask("SELECT Name, PNPDeviceID FROM Win32_NetworkAdapter WHERE PhysicalAdapter=TRUE").Where(o => o.Text("PNPDeviceID") is var id && (id.StartsWith("PCI\\") || id.StartsWith("USB\\"))))
            yield return Driven(new[] { "Wi-Fi", "WiFi", "Wireless", "802.11" }.Any(w => o.Text("Name").Contains(w, StringComparison.OrdinalIgnoreCase)) ? "Wi-Fi" : "Network", o.Text("Name"), "", o.Text("PNPDeviceID"));
        foreach (var o in Tool.Ask("SELECT Name, PNPDeviceID FROM Win32_SoundDevice").DistinctBy(o => o.Text("Name"))) yield return Driven("Sound", o.Text("Name"), "", o.Text("PNPDeviceID"));
        foreach (var o in Tool.Ask("SELECT FriendlyName, Size FROM MSFT_PhysicalDisk", @"root\Microsoft\Windows\Storage")) yield return Plain("Drive", o.Text("FriendlyName"), $"{Math.Round(o.Number("Size") / 1e9):0} GB on the label");
        var screens = Tool.Ask("SELECT UserFriendlyName FROM WmiMonitorID WHERE Active=TRUE", @"root\wmi").Select(o => o["UserFriendlyName"] is ushort[] n ? new string([.. n.TakeWhile(c => c != 0).Select(c => (char)c)]) : "").ToList();
        foreach (var s in screens) yield return Plain("Screen", s == "" ? "Built-in screen" : s, "");
    }
    static Part Plain(string what, string name, string note) => new(what, Nice(name), note, "", null, "", []);

    /// The numbers a driver update names to say which part it is for.
    static string[] Ids(string device)
    {
        using var k = Reg.Open(Registry.LocalMachine, @"SYSTEM\CurrentControlSet\Enum\" + device);
        return k == null ? [] : [.. new[] { "HardwareID", "CompatibleIDs" }.SelectMany(n => Reg.Text(k, n).Split('\n')).Where(t => t != "")];
    }

    /// The usual question to Windows stops counting at 4 GB, so this reads what the driver wrote down.
    static long VideoMemory(string name)
    {
        using var k = Reg.Open(Registry.LocalMachine, @"SYSTEM\CurrentControlSet\Control\Class\{4d36e968-e325-11ce-bfc1-08002be10318}");
        foreach (var n in k == null ? [] : Reg.Keys(k)) { using var c = Reg.Open(k!, n); if (c != null && Nice(Reg.Text(c, "DriverDesc")) == Nice(name) && c.GetValue("HardwareInformation.qwMemorySize") is long b) return b; }
        return 0;
    }

    // ---- live

    static readonly Lock gate = new();
    static List<Meter> now = [];
    static DateTime asked;
    static Thread? sampler;

    /// The newest numbers. They are only collected while somebody looks.
    public static List<Meter> Live()
    {
        lock (gate)
        {
            asked = DateTime.UtcNow;
            if (sampler == null) (sampler = new Thread(Sample) { IsBackground = true, Name = "live" }).Start();
        }
        for (var i = 0; i < 30; i++) { lock (gate) if (now.Count > 0) return now; Thread.Sleep(100); }
        return [];
    }

    static void Sample()
    {
        var past = new Dictionary<string, Queue<int>>();
        var before = Times();
        var card = -1L;
        while (true)
        {
            // Windows can take seconds for its first answer about the graphics card and the clock, so the first round goes without them.
            var first = now.Count == 0;
            if (!first && card < 0) card = VideoMemoryAll();
            Thread.Sleep(first ? 300 : 1000);
            var t = Times();
            var cpu = t.All > before.All ? 100 - (int)(100 * (t.Idle - before.Idle) / (t.All - before.All)) : 0;
            before = t;
            var m = new MemoryStatus { Size = Marshal.SizeOf<MemoryStatus>() };
            GlobalMemoryStatusEx(ref m);
            var l = new List<(string, int, string)> { ("Processor", cpu, first ? $"{Environment.ProcessorCount} threads" : Clock()), ("Memory", m.Load, $"{(m.Total - m.Free) / (double)(1L << 30):0.0} of {GB((long)m.Total)}") };
            // The busiest kind of work the card does, the same way Task Manager counts it.
            var engines = first ? [] : Tool.Ask("SELECT Name, UtilizationPercentage FROM Win32_PerfFormattedData_GPUPerformanceCounters_GPUEngine");
            if (engines.Count > 0 && Parts.Any(p => p.What == "Graphics card"))
                l.Add(("Graphics card", (int)Math.Min(100, engines.GroupBy(o => o.Text("Name")[(o.Text("Name").IndexOf("_luid", StringComparison.Ordinal) + 1)..]).Max(g => g.Sum(o => o.Number("UtilizationPercentage")))), card == 0 ? "" : $"{Tool.Ask("SELECT DedicatedUsage FROM Win32_PerfFormattedData_GPUPerformanceCounters_GPUAdapterMemory").Sum(o => o.Number("DedicatedUsage")) / (double)(1L << 30):0.0} of {GB(card)} used"));
            lock (gate)
            {
                now = [.. l.Select(x =>
                {
                    if (!past.TryGetValue(x.Item1, out var q)) past[x.Item1] = q = new(Enumerable.Repeat(x.Item2, 39));
                    q.Enqueue(x.Item2);
                    while (q.Count > 40) q.Dequeue();
                    return new Meter(x.Item1, x.Item2, x.Item3, [.. q]);
                })];
                if (DateTime.UtcNow - asked > TimeSpan.FromSeconds(10)) { sampler = null; now = []; return; }
            }
        }
    }

    static long VideoMemoryAll() => Parts.Where(p => p.What == "Graphics card").Sum(p => VideoMemory(p.Name));
    static string Clock() => Tool.Ask("SELECT ProcessorFrequency, PercentProcessorPerformance FROM Win32_PerfFormattedData_Counters_ProcessorInformation WHERE Name='_Total'").FirstOrDefault() is { } o && o.Number("ProcessorFrequency") * o.Number("PercentProcessorPerformance") is > 0 and var x ? $"{x / 100_000.0:0.0} GHz" : $"{Environment.ProcessorCount} threads";
    static (long Idle, long All) Times() => GetSystemTimes(out var i, out var k, out var u) ? (i, k + u) : default;

    [StructLayout(LayoutKind.Sequential)] struct MemoryStatus { public int Size, Load; public ulong Total, Free, P1, P2, V1, V2, V3; }
    [DllImport("kernel32.dll")] static extern bool GlobalMemoryStatusEx(ref MemoryStatus m);
    [DllImport("kernel32.dll")] static extern bool GetSystemTimes(out long idle, out long kernel, out long user);
}
