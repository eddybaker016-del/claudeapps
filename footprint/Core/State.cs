using System.Globalization;
using System.Text.Json;

namespace Footprint.Core;

/// What Footprint remembers between two times it is opened.
public sealed class State
{
    public long Total { get; set; }
    public DateTime? Cleaned { get; set; }
    public Dictionary<string, long> Months { get; set; } = [];
    public bool AutoWeek { get; set; }
    public bool AutoFull { get; set; }
    public DateTime? AutoCleaned { get; set; }
    public bool Weekly { get; set; } = true;
    public DateTime? Checked { get; set; }
    public List<AppUpdate> Apps { get; set; } = [];
    public List<DriverUpdate> Drivers { get; set; } = [];
    public HashSet<string> Hidden { get; set; } = [];
    public HashSet<string> Told { get; set; } = [];
    /// What fills drive C:, because adding it up takes minutes.
    public long Windows { get; set; }
    public Dictionary<string, long> Programs { get; set; } = []; // per drive
    public Dictionary<string, long> Sizes { get; set; } = []; // per app folder
    public long OldParts { get; set; }
    public DateTime? Measured { get; set; }

    static string Key(DateTime d) => d.ToString("yyyy-MM", CultureInfo.InvariantCulture);

    public void Freed(long bytes, DateTime now)
    {
        (Total, Cleaned) = (Total + bytes, now);
        Months[Key(now)] = Months.GetValueOrDefault(Key(now)) + bytes;
    }

    public List<(string Name, long Bytes)> LastMonths(DateTime now) => [.. Enumerable.Range(-4, 5).Select(i => now.AddMonths(i)).Select(d => (d.ToString("MMM", CultureInfo.InvariantCulture), Months.GetValueOrDefault(Key(d))))];

    // The task runs once a day at about the same time, so a few hours of slack keep a week from becoming eight days.
    static bool Ago(DateTime? last, DateTime now, double days) => last == null || now - last > TimeSpan.FromDays(days) - TimeSpan.FromHours(4);
    /// free: the part of drive C: that is free, from 0 to 1.
    public bool CleanDue(DateTime now, double free) => AutoWeek && Ago(AutoCleaned, now, 7) || AutoFull && free < .1 && Ago(AutoCleaned, now, 1);
    public bool CheckDue(DateTime now) => Weekly && Ago(Checked, now, 7);

    /// How many updates the person was not told about yet.
    public int News()
    {
        var now = Apps.Select(a => a.Id + " " + a.Next).Concat(Drivers.Where(d => !Hidden.Contains(d.Id)).Select(d => d.Id)).ToHashSet();
        var n = now.Count(x => !Told.Contains(x));
        Told = now;
        return n;
    }
}

/// The state in a file. A damaged one is put aside, and Footprint starts fresh.
public sealed class StateFile(string file)
{
    readonly Lock gate = new();

    public State Read()
    {
        lock (gate)
        {
            if (!File.Exists(file)) return new();
            try { return JsonSerializer.Deserialize<State>(File.ReadAllText(file)) ?? new(); }
            catch (JsonException) { File.Move(file, $"{file}.damaged-{DateTime.Now:yyyyMMdd-HHmmss}", true); return new(); }
        }
    }

    public State Change(Action<State> f)
    {
        lock (gate)
        {
            var s = Read();
            f(s);
            File.WriteAllText(file + ".new", JsonSerializer.Serialize(s));
            File.Move(file + ".new", file, true); // whole or not at all, also when the power goes
            return s;
        }
    }
}
