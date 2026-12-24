using System.Diagnostics;
using System.Text;
using Footprint.Core;

namespace Footprint.Windows;

public sealed record Doubt(string Path, string Who);
public sealed record Check(string State, int Done = 0, int All = 0, int Good = 0, bool Damaged = false, string File = "", string Why = "", DateTime? At = null)
{
    public IReadOnlyList<Doubt> Bad { get; init; } = [];
    public IReadOnlyList<Doubt> Unknown { get; init; } = [];
    public IReadOnlyList<Doubt> Unsigned { get; init; } = [];
}

/// Looks for files that were tampered with, using only what is built into Windows. Never repairs, moves or deletes anything.
public sealed class SecurityCheck(Store store)
{
    readonly Lock gate = new();
    readonly Dictionary<string, Check> jobs = new() { ["windows"] = new("none"), ["programs"] = new("none"), ["deep"] = new("none"), ["file"] = new("none") };
    readonly Dictionary<string, CancellationTokenSource> running = [];

    public Dictionary<string, Check> Jobs { get { lock (gate) return new(jobs); } }

    /// Starts in the background. A check that is already going is left alone.
    public void Start(string what, string? file = null)
    {
        Func<CancellationToken, Check> work = what switch
        {
            "windows" => s => Signatures(what, WindowsFiles(), true, s),
            "programs" => s => Signatures(what, ProgramFiles(), false, s),
            "deep" => Deep,
            "file" when File.Exists(file) => s => Defender(Path.GetFullPath(file), s),
            "file" => throw new InvalidOperationException("This file is no longer there"),
            _ => throw new InvalidOperationException("Unknown check")
        };
        var stop = new CancellationTokenSource();
        lock (gate)
        {
            if (running.ContainsKey(what)) return;
            running[what] = stop;
            jobs[what] = new("busy");
        }
        new Thread(() =>
        {
            Check r;
            try { r = work(stop.Token); if (stop.IsCancellationRequested) r = new("stopped"); }
            catch (Exception e) { r = stop.IsCancellationRequested ? new("stopped") : new("failed", Why: e.Message); }
            lock (gate) { jobs[what] = r with { At = DateTime.UtcNow }; running.Remove(what); }
            stop.Dispose();
        }) { IsBackground = true, Name = "Check " + what }.Start();
    }
    public void Stop(string what) { lock (gate) if (running.TryGetValue(what, out var s)) s.Cancel(); }
    void Tell(string what, int done, int all) { lock (gate) jobs[what] = new("busy", done, all); }

    // ---- signatures

    static readonly System.IO.EnumerationOptions here = new() { IgnoreInaccessible = true }, below = new() { IgnoreInaccessible = true, RecurseSubdirectories = true };
    static bool Code(string f) => WinPath.Ext(f) is ".exe" or ".dll" or ".sys" or ".ocx" or ".cpl" or ".scr";
    static List<string> WindowsFiles()
    {
        var (sys, win) = (Environment.SystemDirectory, Environment.GetFolderPath(Environment.SpecialFolder.Windows));
        return [.. new[] { (win, here), (sys, here), (Path.Combine(win, "SysWOW64"), here), (Path.Combine(sys, "drivers"), below), (Path.Combine(sys, "wbem"), here), (Path.Combine(sys, "WindowsPowerShell"), below) }
            .Where(p => Directory.Exists(p.Item1)).SelectMany(p => Directory.EnumerateFiles(p.Item1, "*", p.Item2)).Where(Code)];
    }
    List<string> ProgramFiles() => [.. store.Programs().SelectMany(p => store.Items(p.Id)).Where(i => i.Kind is ItemKind.File or ItemKind.Dll && Code(i.Path)).Select(i => i.Path).Distinct(StringComparer.OrdinalIgnoreCase).Where(File.Exists)];

    // One path in, one answer out. Both as base64, so no name can break the lines or be read as a command.
    const string Ask = "while($null -ne ($l=[Console]::In.ReadLine())){$s=$null;try{$s=Get-AuthenticodeSignature -LiteralPath ([Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($l))) -ErrorAction Stop}catch{};$w='';if($s.SignerCertificate){$w=$s.SignerCertificate.GetNameInfo('SimpleName',$false)};[Console]::Out.WriteLine([string]$s.Status+'|'+[Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($w)))}";

    Check Signatures(string what, List<string> files, bool windowsFiles, CancellationToken stop)
    {
        Tell(what, 0, files.Count);
        var (good, done, bad, unknown, unsigned) = (0, 0, new List<Doubt>(), new List<Doubt>(), new List<Doubt>());
        if (files.Count == 0) return new("done");
        using var p = Process.Start(WindowsParts.PowerShellStart(Ask))!;
        using var _ = stop.Register(() => Kill(p));
        try { p.PriorityClass = ProcessPriorityClass.BelowNormal; } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception) { }
        foreach (var f in files)
        {
            p.StandardInput.WriteLine(Convert.ToBase64String(Encoding.UTF8.GetBytes(f)));
            p.StandardInput.Flush();
            if (p.StandardOutput.ReadLine() is not { } line || line.IndexOf('|') is not (>= 0 and var i)) throw new InvalidOperationException("Windows stopped answering");
            var (status, who) = (line[..i], Encoding.UTF8.GetString(Convert.FromBase64String(line[(i + 1)..])));
            if (status == "") { if (File.Exists(f)) unsigned.Add(new(f, "Windows could not read it")); }
            else switch (Signature.Judge(status, windowsFiles, status == "NotSigned" && SaysWindows(f)))
            {
                case Verdict.Good: good++; break;
                case Verdict.Changed: bad.Add(new(f, who == "" ? "" : "Signed by " + who)); break;
                case Verdict.Unknown: unknown.Add(new(f, "")); break;
                default: unsigned.Add(new(f, who == "" ? "" : "Signed by " + who)); break;
            }
            if (++done % 10 == 0) Tell(what, done, files.Count);
        }
        p.StandardInput.Close();
        return new("done", done, files.Count, good) { Bad = bad, Unknown = unknown, Unsigned = unsigned };
    }
    static bool SaysWindows(string f)
    {
        try { return FileVersionInfo.GetVersionInfo(f) is var v && v.CompanyName?.Contains("Microsoft") == true && v.ProductName?.Contains("Windows") == true; }
        catch (Exception e) when (e is IOException or ArgumentException) { return false; }
    }
    static void Kill(Process p) { try { p.Kill(true); } catch (Exception e) when (e is InvalidOperationException or System.ComponentModel.Win32Exception) { } }

    // ---- Windows' own check of its protected files

    static readonly string log = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), @"Logs\CBS\CBS.log");
    static long LogEnd() => new FileInfo(log) is { Exists: true } f ? f.Length : 0;

    Check Deep(CancellationToken stop)
    {
        Tell("deep", 0, 100);
        var from = LogEnd();
        // verifyonly: finds, and leaves everything as it is.
        using var p = Process.Start(new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "sfc.exe"), "/verifyonly") { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, StandardOutputEncoding = Encoding.Unicode })!;
        using var _ = stop.Register(() => Kill(p));
        var (line, last, percent) = (new StringBuilder(), "", 0);
        for (int c; (c = p.StandardOutput.Read()) >= 0;)
        {
            if (c is not ('\r' or '\n')) { line.Append((char)c); continue; }
            var t = line.ToString().Trim();
            line.Clear();
            if (t == "") continue;
            last = t;
            if (SfcLog.Percent(t) is { } n) Tell("deep", percent = Math.Min(n, 100), 100);
        }
        p.WaitForExit();
        stop.ThrowIfCancellationRequested();
        if (percent < 100) throw new InvalidOperationException(last);
        Thread.Sleep(3000); // the log is written a moment later
        using var s = new FileStream(log, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
        if (s.Length >= from) s.Position = from; // else Windows started a new log meanwhile
        using var r = new StreamReader(s, Encoding.UTF8);
        var (finished, damaged) = SfcLog.Read(r.ReadToEnd());
        if (!finished) throw new InvalidOperationException("Windows finished, but its notes about the result could not be found. It said: " + last);
        return new("done", 100, 100, Damaged: damaged.Count > 0) { Bad = [.. damaged.Select(d => new Doubt(d, ""))] };
    }

    // ---- Microsoft Defender

    static string? DefenderExe()
    {
        var platform = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData), @"Microsoft\Windows Defender\Platform");
        var newest = Directory.Exists(platform) ? Directory.GetDirectories(platform).OrderByDescending(d => Version.TryParse(Path.GetFileName(d).Split('-')[0], out var v) ? v : new Version(0, 0)) : Enumerable.Empty<string>();
        return newest.Append(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Windows Defender")).Select(d => Path.Combine(d, "MpCmdRun.exe")).FirstOrDefault(File.Exists);
    }

    Check Defender(string file, CancellationToken stop)
    {
        var exe = DefenderExe() ?? throw new InvalidOperationException("Microsoft Defender is not on this PC.");
        var start = new ProcessStartInfo(exe) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true };
        foreach (var a in new[] { "-Scan", "-ScanType", "3", "-File", file, "-DisableRemediation" }) start.ArgumentList.Add(a); // only tells, does not remove
        using var p = Process.Start(start)!;
        using var _ = stop.Register(() => Kill(p));
        var text = p.StandardOutput.ReadToEnd();
        p.WaitForExit();
        stop.ThrowIfCancellationRequested();
        return Signature.Threat(p.ExitCode, text) switch
        {
            true => new("done", 1, 1, File: file) { Bad = [new(file, "")] },
            false => new("done", 1, 1, 1, File: file),
            null => throw new InvalidOperationException("Microsoft Defender could not scan this file. It may be turned off, for example because you have another antivirus.")
        };
    }
}
