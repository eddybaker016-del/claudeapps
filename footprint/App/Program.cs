using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;
using Footprint.App;
using Footprint.Core;
using Footprint.Windows;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

static class Program
{
    const string Task = "Footprint";

    [STAThread]
    static int Main(string[] args)
    {
        if (args.Contains("--register")) return Register();
        if (args.Contains("--unregister")) return Tasks("/Delete", "/TN", Task, "/F");
        ApplicationConfiguration.Initialize();
        if (args.Contains("--check")) return DailyCheck.Run();
        using var show = new EventWaitHandle(false, EventResetMode.AutoReset, "Footprint-Show", out var first);
        if (!first) { show.Set(); return 0; } // already open: bring that one to the front
        using var w = new MainWindow(args.SkipWhile(a => a != "--smoke").Skip(1).FirstOrDefault());
        // Only once the window is there: until then it can't be asked anything. A signal sent before waits for it.
        w.Shown += (_, _) => new Thread(() =>
        {
            try { while (true) { show.WaitOne(); w.BeginInvoke(w.Open); } }
            catch (InvalidOperationException) { } // the window is closing
        }) { IsBackground = true }.Start();
        Application.Run(w);
        return w.Failed ? 1 : 0;
    }

    /// Once a day, for whoever is signed in, as administrator. If the PC was off, it runs the next time it's on.
    /// It looks at what is due, does that and stops. Nothing keeps running.
    static int Register()
    {
        var exe = System.Security.SecurityElement.Escape(Environment.ProcessPath);
        var f = Path.GetTempFileName();
        File.WriteAllText(f, $"""
            <?xml version="1.0" encoding="UTF-16"?>
            <Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
              <Triggers><CalendarTrigger><StartBoundary>2026-01-01T12:15:00</StartBoundary><Enabled>true</Enabled><ScheduleByDay><DaysInterval>1</DaysInterval></ScheduleByDay></CalendarTrigger></Triggers>
              <Principals><Principal id="Author"><GroupId>S-1-5-32-544</GroupId><RunLevel>HighestAvailable</RunLevel></Principal></Principals>
              <Settings>
                <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
                <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
                <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
                <StartWhenAvailable>true</StartWhenAvailable>
                <ExecutionTimeLimit>PT2H</ExecutionTimeLimit>
                <Priority>7</Priority>
              </Settings>
              <Actions Context="Author"><Exec><Command>{exe}</Command><Arguments>--check</Arguments></Exec></Actions>
            </Task>
            """, System.Text.Encoding.Unicode);
        try { return Tasks("/Create", "/TN", Task, "/XML", f, "/F"); } finally { File.Delete(f); }
    }

    static int Tasks(params string[] args)
    {
        using var p = Process.Start(new ProcessStartInfo("schtasks.exe", args) { UseShellExecute = false, CreateNoWindow = true })!;
        p.WaitForExit();
        return p.ExitCode;
    }
}

/// What the daily task does. It says something only when there is something new.
static class DailyCheck
{
    public static int Run()
    {
        var state = Data.Open();
        var c = new DriveInfo(Path.GetPathRoot(Environment.SystemDirectory)!);
        var said = new List<string>();
        if (state.Read().CleanDue(DateTime.UtcNow, c.AvailableFreeSpace / (double)c.TotalSize))
        {
            var (freed, _) = Cleaner.Clean(state, Cleaner.Scan(state).Where(i => i.Safe).Select(i => i.Id));
            state.Change(s => s.AutoCleaned = DateTime.UtcNow);
            if (freed >= 1 << 20) said.Add(freed >= 1 << 30 ? $"Cleaned {freed / (double)(1 << 30):0.0} GB." : $"Cleaned {freed >> 20} MB.");
        }
        if (state.Read().CheckDue(DateTime.UtcNow))
        {
            Updates.Check(state); // without internet it tries again tomorrow
            var n = 0;
            state.Change(s => n = s.News());
            if (n > 0) said.Add(n == 1 ? "1 new update for this PC." : $"{n} new updates for this PC.");
        }
        if (said.Count > 0) Say(string.Join(' ', said));
        return 0;
    }

    static void Say(string text)
    {
        using var icon = new NotifyIcon { Icon = new Icon(Path.Combine(AppContext.BaseDirectory, "footprint.ico")), Text = "Footprint", Visible = true };
        using var end = new System.Windows.Forms.Timer { Interval = 20_000 };
        end.Tick += (_, _) => Application.ExitThread();
        icon.BalloonTipClosed += (_, _) => Application.ExitThread();
        icon.BalloonTipClicked += (_, _) => { Process.Start(Environment.ProcessPath!)?.Dispose(); Application.ExitThread(); };
        icon.ShowBalloonTip(15_000, "Footprint", text, ToolTipIcon.None);
        end.Start();
        Application.Run();
    }
}

sealed class MainWindow : Form
{
    const string Home = "https://footprint.example/";
    static readonly JsonSerializerOptions json = new(JsonSerializerDefaults.Web);
    readonly WebView2 web = new() { Dock = DockStyle.Fill };
    readonly StateFile state = Data.Open();
    readonly Api api;
    readonly string? smoke;
    public bool Failed { get; private set; }

    public MainWindow(string? smoke)
    {
        this.smoke = smoke;
        Text = "Footprint";
        Icon = new Icon(Path.Combine(AppContext.BaseDirectory, "footprint.ico"));
        MaximizeBox = false; // a compact window, never full screen
        StartPosition = FormStartPosition.Manual; // OnLoad places it
        BackColor = web.DefaultBackgroundColor = Application.SystemColorMode == SystemColorMode.Dark ? Color.FromArgb(0x16, 0x1b, 0x1a) : Color.White; // no flash before the page is there
        Controls.Add(web);
        api = new Api(state, o => OnWindow(() => Send(o)));
        _ = Load();
    }

    /// 980 by 660, larger when Windows shows everything larger, and never larger than the screen.
    protected override void OnLoad(EventArgs e)
    {
        var area = Screen.FromPoint(Cursor.Position).WorkingArea;
        Location = area.Location; // first onto the screen it opens on, which sets how large Windows shows things
        var edge = Size - ClientSize;
        Size At(int w, int h) => new(Math.Min(LogicalToDeviceUnits(w) + edge.Width, area.Width), Math.Min(LogicalToDeviceUnits(h) + edge.Height, area.Height));
        MinimumSize = At(840, 520);
        Size = At(980, 660);
        Location = new Point(area.X + (area.Width - Width) / 2, area.Y + (area.Height - Height) / 2);
        base.OnLoad(e);
    }

    /// The page draws the title bar. Windows still draws the border and the shadow, and the sides and the bottom still resize.
    protected override void WndProc(ref Message m)
    {
        const int WM_NCCALCSIZE = 0x83, Top = 4;
        if (m.Msg != WM_NCCALCSIZE || m.WParam == 0) { base.WndProc(ref m); return; }
        var top = Marshal.ReadInt32(m.LParam, Top);
        base.WndProc(ref m);
        Marshal.WriteInt32(m.LParam, Top, top);
    }

    public void Open()
    {
        if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
        Activate();
    }

    void OnWindow(Action a) { try { if (IsHandleCreated) BeginInvoke(a); } catch (InvalidOperationException) { } } // the window is closing
    void Send(object o) { if (web.CoreWebView2 != null) web.CoreWebView2.PostWebMessageAsJson(JsonSerializer.Serialize(o, json)); }

    /// What takes long and nobody waits for: the picture of the drive, and the weekly look for updates.
    void Background()
    {
        try
        {
            if (state.Read().CheckDue(DateTime.UtcNow)) { Updates.Check(state); OnWindow(() => Send(new { ev = "updates" })); }
            api.Measure();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or InvalidOperationException) { } // the pages show what is known, and it tries again next time
    }

    new async System.Threading.Tasks.Task Load()
    {
        try
        {
            var cache = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Footprint", "WebView");
            await web.EnsureCoreWebView2Async(await CoreWebView2Environment.CreateAsync(null, cache));
        }
        catch (WebView2RuntimeNotFoundException)
        {
            if (smoke != null) { Failed = true; Close(); return; }
            MessageBox.Show("Footprint needs Microsoft's WebView2, which comes with Windows 11. Install it from microsoft.com, then open Footprint again.", "Footprint");
            return;
        }
        var c = web.CoreWebView2;
        c.Settings.AreDefaultContextMenusEnabled = c.Settings.AreDevToolsEnabled = c.Settings.IsStatusBarEnabled = c.Settings.AreBrowserAcceleratorKeysEnabled = false;
        c.Settings.IsNonClientRegionSupportEnabled = true; // the strip at the top of the page moves the window
        c.SetVirtualHostNameToFolderMapping("footprint.example", Path.Combine(AppContext.BaseDirectory, "ui"), CoreWebView2HostResourceAccessKind.Deny);
        // This window runs as administrator, so it only ever shows its own pages.
        c.NavigationStarting += (_, e) => e.Cancel = !e.Uri.StartsWith(Home, StringComparison.Ordinal);
        c.NewWindowRequested += (_, e) => { e.Handled = true; api.OpenSite(e.Uri); }; // websites open in the normal browser
        c.WebMessageReceived += (_, e) => { if (e.Source.StartsWith(Home, StringComparison.Ordinal)) _ = Answer(e.WebMessageAsJson); };
        c.Navigate(Home + "index.html");
        new Thread(Background) { IsBackground = true, Priority = ThreadPriority.BelowNormal, Name = "background" }.Start();
        if (smoke != null) await Smoke(c);
    }

    async System.Threading.Tasks.Task Answer(string text)
    {
        using var d = JsonDocument.Parse(text);
        var id = d.RootElement.GetProperty("id").GetInt32();
        var (method, args) = (d.RootElement.GetProperty("m").GetString()!, d.RootElement.GetProperty("a").Clone());
        if (method is "minimize" or "close") { if (method == "close") Close(); else WindowState = FormWindowState.Minimized; return; }
        string reply;
        try
        {
            // Turned into text on the background thread too, because some answers are worked out while they are written.
            var r = await System.Threading.Tasks.Task.Run(() => JsonSerializer.Serialize(api.Call(method, args), json));
            reply = $"{{\"id\":{id},\"r\":{r}}}";
        }
        catch (Exception e) { reply = JsonSerializer.Serialize(new { id, error = e.Message }, json); }
        if (!IsDisposed) web.CoreWebView2.PostWebMessageAsJson(reply);
    }

    /// Test run: opens every page, saves a picture of each and reports any error.
    async System.Threading.Tasks.Task Smoke(CoreWebView2 c)
    {
        try
        {
            Directory.CreateDirectory(smoke!);
            await System.Threading.Tasks.Task.Delay(3000);
            // The whole window as it is on the screen, with its border.
            Activate();
            using (var b = new Bitmap(Width, Height))
            {
                using (var g = Graphics.FromImage(b)) g.CopyFromScreen(Location, Point.Empty, Size);
                b.Save(Path.Combine(smoke!, "window.png"));
            }
            var strip = await c.ExecuteScriptAsync("innerWidth + ' by ' + innerHeight + ', strip ' + getComputedStyle(document.getElementById('cap')).appRegion");
            File.AppendAllText(Path.Combine(smoke!, "pages.txt"), $"window: {Size}, inside {ClientSize}, page {strip}\n");
            if (!strip.Contains("strip drag") || ClientSize.Height < Height - LogicalToDeviceUnits(20)) Failed = true;
            foreach (var p in new[] { "cleanup", "cleanup-big", "cleanup-twice", "update", "computer", "apps", "startup" })
            {
                var view = p.Split('-');
                await c.ExecuteScriptAsync(view.Length > 1 ? $"go('cleanup').then(() => A.view('{view[1]}'))" : $"go('{p}')");
                for (var i = 0; i < 300; i++) { await System.Threading.Tasks.Task.Delay(1000); if (await c.ExecuteScriptAsync($"!!S.data && S.view === '{(view.Length > 1 ? view[1] : "clean")}' || !!window.lastError") == "true") break; }
                await System.Threading.Tasks.Task.Delay(1500);
                var t = await c.ExecuteScriptAsync("document.querySelector('h1').textContent + ' | ' + (window.lastError || (S.data ? 'ok' : 'no answer')) + ' | ' + document.getElementById('m').innerText.length");
                File.AppendAllText(Path.Combine(smoke!, "pages.txt"), $"{p}: {t}\n");
                if (!t.Contains("| ok |")) Failed = true;
                using var f = File.Create(Path.Combine(smoke!, p + ".png"));
                await c.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png, f);
            }
        }
        catch (Exception e) { Failed = true; File.AppendAllText(Path.Combine(smoke!, "pages.txt"), e + "\n"); }
        Close();
    }
}
