using System.Diagnostics;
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
        using var show = new EventWaitHandle(false, EventResetMode.AutoReset, "Footprint-Show", out var first);
        if (!first) { show.Set(); return 0; } // already running: bring that one to the front
        ApplicationConfiguration.Initialize();
        var smoke = args.SkipWhile(a => a != "--smoke").Skip(1).FirstOrDefault();
        using var w = new MainWindow(args.Contains("--tray"), smoke);
        new Thread(() => { while (true) { show.WaitOne(); w.BeginInvoke(w.Open); } }) { IsBackground = true }.Start();
        Application.Run(w);
        return w.Failed ? 1 : 0;
    }

    /// Starts with Windows, for whoever signs in, as administrator. Written out in full because the
    /// default for a task is to stop after three days and not to run on battery.
    static int Register()
    {
        var exe = System.Security.SecurityElement.Escape(Environment.ProcessPath);
        var f = Path.GetTempFileName();
        File.WriteAllText(f, $"""
            <?xml version="1.0" encoding="UTF-16"?>
            <Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
              <Triggers><LogonTrigger><Enabled>true</Enabled></LogonTrigger></Triggers>
              <Principals><Principal id="Author"><GroupId>S-1-5-32-544</GroupId><RunLevel>HighestAvailable</RunLevel></Principal></Principals>
              <Settings>
                <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
                <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
                <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
                <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>
                <Priority>5</Priority>
              </Settings>
              <Actions Context="Author"><Exec><Command>{exe}</Command><Arguments>--tray</Arguments></Exec></Actions>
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

sealed class MainWindow : Form
{
    const string Home = "https://footprint.example/";
    static readonly JsonSerializerOptions json = new(JsonSerializerDefaults.Web);
    readonly WebView2 web = new() { Dock = DockStyle.Fill };
    readonly NotifyIcon tray;
    readonly Store store;
    readonly Api api;
    readonly CancellationTokenSource stop = new();
    readonly string? smoke;
    readonly bool hidden;
    bool quitting;
    public bool Failed { get; private set; }

    public MainWindow(bool hidden, string? smoke)
    {
        (this.hidden, this.smoke) = (hidden, smoke);
        Text = "Footprint";
        Icon = new Icon(Path.Combine(AppContext.BaseDirectory, "footprint.ico"));
        ClientSize = new Size(1180, 780);
        MinimumSize = new Size(420, 500);
        StartPosition = FormStartPosition.CenterScreen;
        Controls.Add(web);
        store = Data.Open();
        api = new Api(store, Data.Remover(store), f => Invoke(f), o => { if (IsHandleCreated) BeginInvoke(() => Send(o)); });
        var menu = new ContextMenuStrip();
        menu.Items.Add("Open Footprint", null, (_, _) => Open());
        menu.Items.Add("Stop watching and quit", null, (_, _) => { quitting = true; Close(); });
        tray = new NotifyIcon { Icon = Icon, Text = "Footprint is starting", ContextMenuStrip = menu, Visible = true };
        tray.DoubleClick += (_, _) => Open();
        tray.BalloonTipClicked += (_, _) => Open();
        _ = Handle; // so background work can reach this window even while it is hidden
        watching = new Thread(Watch) { IsBackground = true, Name = "watch" };
        watching.Start();
        _ = Load();
    }

    // Started with Windows: stay in the tray.
    protected override void SetVisibleCore(bool value) => base.SetVisibleCore(value && (!hidden || opened));
    bool opened;
    public void Open()
    {
        opened = true;
        Show();
        if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
        Activate();
    }

    readonly Thread watching;
    void Watch()
    {
        var w = new Watcher(store, () => api.Folder, api.KeepIn);
        w.Notice += m => OnWindow(() => Notice(m));
        w.Downloaded += api.Saved.Arrived;
        w.Placed += api.Saved.Placed;
        w.State += p => OnWindow(() => Watching(p));
        w.Run(stop.Token);
    }
    void OnWindow(Action a) { try { BeginInvoke(a); } catch (InvalidOperationException) { } } // the window is closing

    void Watching(string? why)
    {
        if (why != null && api.Problem != why && why != "Starting") tray.ShowBalloonTip(6000, "Footprint is not watching", why, ToolTipIcon.Warning);
        api.Problem = why;
        tray.Text = why == null ? "Footprint is watching for installs" : "Footprint is NOT watching";
        Send(new { ev = "watching", problem = why });
    }

    void Notice(string m)
    {
        var done = m.StartsWith("Installed") || m.StartsWith("Updated");
        if (done) tray.ShowBalloonTip(6000, "Footprint", m, ToolTipIcon.None);
        Send(new { ev = "notice", text = m });
        if (done) System.Threading.Tasks.Task.Run(api.BackUpInstallers);
    }

    void Send(object o) { if (web.CoreWebView2 != null) web.CoreWebView2.PostWebMessageAsJson(JsonSerializer.Serialize(o, json)); }

    new async System.Threading.Tasks.Task Load()
    {
        try
        {
            var cache = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Footprint", "WebView");
            await web.EnsureCoreWebView2Async(await CoreWebView2Environment.CreateAsync(null, cache));
        }
        catch (WebView2RuntimeNotFoundException)
        {
            if (smoke != null) { Failed = true; quitting = true; Close(); return; }
            MessageBox.Show("Footprint needs Microsoft's WebView2, which comes with Windows 11. Install it from microsoft.com, then open Footprint again.", "Footprint");
            return;
        }
        var c = web.CoreWebView2;
        c.Settings.AreDefaultContextMenusEnabled = c.Settings.AreDevToolsEnabled = c.Settings.IsStatusBarEnabled = c.Settings.AreBrowserAcceleratorKeysEnabled = false;
        c.SetVirtualHostNameToFolderMapping("footprint.example", Path.Combine(AppContext.BaseDirectory, "ui"), CoreWebView2HostResourceAccessKind.Deny);
        // This window runs as administrator, so it only ever shows its own pages.
        c.NavigationStarting += (_, e) => e.Cancel = !e.Uri.StartsWith(Home, StringComparison.Ordinal);
        c.NewWindowRequested += (_, e) => e.Handled = true;
        c.WebMessageReceived += (_, e) => { if (e.Source.StartsWith(Home, StringComparison.Ordinal)) _ = Answer(e.WebMessageAsJson); };
        c.Navigate(Home + "index.html");
        if (smoke != null) await Smoke(c);
    }

    async System.Threading.Tasks.Task Answer(string text)
    {
        using var d = JsonDocument.Parse(text);
        var id = d.RootElement.GetProperty("id").GetInt32();
        var (method, args) = (d.RootElement.GetProperty("m").GetString()!, d.RootElement.GetProperty("a").Clone());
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
            await System.Threading.Tasks.Task.Delay(6000);
            foreach (var p in new[] { "home", "programs", "search", "cleanup", "installers", "startup", "downloads", "space", "compare", "alerts", "unused", "internet", "backups", "program" })
            {
                await c.ExecuteScriptAsync(p == "program" ? "go('program', D.programs[0].id)" : $"go('{p}')");
                await System.Threading.Tasks.Task.Delay(1500);
                var t = await c.ExecuteScriptAsync("document.querySelector('h1').textContent + ' | ' + (window.lastError || 'ok') + ' | ' + document.getElementById('m').innerText.length + ' | ' + D.programs.length + ' programs, ' + D.alerts.length + ' alerts, ' + (S.data ? S.data.length : '-') + ' rows'");
                File.AppendAllText(Path.Combine(smoke!, "pages.txt"), $"{p}: {t}\n");
                if (!t.Contains("| ok |")) Failed = true;
                using var f = File.Create(Path.Combine(smoke!, p + ".png"));
                await c.CapturePreviewAsync(CoreWebView2CapturePreviewImageFormat.Png, f);
            }
        }
        catch (Exception e) { Failed = true; File.AppendAllText(Path.Combine(smoke!, "pages.txt"), e + "\n"); }
        quitting = true;
        Close();
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!quitting && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            Hide();
            if (store.Setting("trayTip") == null) { store.Set("trayTip", "shown"); tray.ShowBalloonTip(6000, "Footprint keeps watching", "Find it here, next to the clock.", ToolTipIcon.None); }
            return;
        }
        base.OnFormClosing(e);
    }

    // Only now is it certain: Windows can still call off a shutdown while windows are closing.
    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        stop.Cancel();
        tray.Visible = false;
        watching.Join(TimeSpan.FromSeconds(8)); // saves an install that is still going
        base.OnFormClosed(e);
    }
}
