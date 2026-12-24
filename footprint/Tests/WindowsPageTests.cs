using Footprint.Core;
using Xunit;

public class WindowsPageTests
{
    static string Tmp() => Directory.CreateTempSubdirectory("fp").FullName;
    static void Put(string f, int n) { Directory.CreateDirectory(Path.GetDirectoryName(f)!); File.WriteAllBytes(f, new byte[n]); }

    [Fact] public void Folder_sizes_add_up_and_open_level_by_level()
    {
        var d = Tmp(); Put(Path.Combine(d, "a", "b", "x"), 100); Put(Path.Combine(d, "a", "y"), 10); Put(Path.Combine(d, "z"), 5); Put(Path.Combine(d, "c", "w"), 50);
        var t = new FolderTree([d]); t.Scan(default);
        var top = Assert.Single(t.Open(null)!.Rows); Assert.Equal((165L, 4, true), (top.Bytes, top.Files, top.Folder));
        var o = t.Open(d)!; Assert.Equal((165L, 4), (o.Bytes, o.Files));
        Assert.Equal([("a", 110L, true), ("c", 50L, true), ("z", 5L, false)], o.Rows.Select(r => (Path.GetFileName(r.Path), r.Bytes, r.Folder)));
        Assert.Equal([d], t.Open(Path.Combine(d, "a"))!.Up); Assert.Equal([d, Path.Combine(d, "a")], t.Open(Path.Combine(d, "a", "b"))!.Up);
        Directory.Delete(d, true);
    }
    [Fact] public void Only_folders_of_windows_can_be_opened()
    {
        var d = Tmp(); Put(Path.Combine(d, "win", "x"), 1); Put(Path.Combine(d, "windows-mine", "secret"), 1);
        var t = new FolderTree([Path.Combine(d, "win")]); t.Scan(default);
        Assert.Null(t.Open(d)); Assert.Null(t.Open(Path.Combine(d, "windows-mine"))); Assert.Null(t.Open(Path.Combine(d, "win", "..", "windows-mine"))); Assert.Null(t.Open(Path.Combine(d, "win", "gone")));
        Directory.Delete(d, true);
    }
    [Fact] public void Links_are_not_followed_and_single_files_count()
    {
        var d = Tmp(); Put(Path.Combine(d, "win", "x"), 7); Put(Path.Combine(d, "else", "big"), 900); Directory.CreateSymbolicLink(Path.Combine(d, "win", "link"), Path.Combine(d, "else")); Put(Path.Combine(d, "page.sys"), 30);
        var t = new FolderTree([Path.Combine(d, "win"), Path.Combine(d, "page.sys"), Path.Combine(d, "missing")]); t.Scan(default);
        Assert.Equal([30L, 7L], t.Open(null)!.Rows.Select(r => r.Bytes)); Assert.Equal(37, t.Open(null)!.Bytes);
        Directory.Delete(d, true);
    }
    [Fact] public void Many_small_files_are_counted_but_not_all_listed()
    {
        var d = Tmp(); for (var i = 0; i < 320; i++) Put(Path.Combine(d, "f" + i), i + 1);
        var t = new FolderTree([d]); t.Scan(default); var o = t.Open(d)!; Assert.Equal((300, 20, 320), (o.Rows.Count, o.More, o.Rows[0].Bytes)); Directory.Delete(d, true);
    }

    [Theory] [InlineData("Microsoft.WindowsCalculator", "Calculator")] [InlineData("Microsoft.ScreenSketch", "Snipping Tool")] [InlineData("Microsoft.BingFinance", "Bing Finance")] [InlineData("Microsoft.UI.Xaml.CBS", "UI Xaml CBS")] [InlineData("windows.immersivecontrolpanel", "Settings")]
    public void App_names_people_know(string id, string name) => Assert.Equal(name, WindowsNames.App(id).Name);

    [Fact] public void A_clean_file_check() => Assert.Equal((true, 0), Sfc("Info CSI 00000006 [SR] Verifying 100 components\nInfo CSI 00000009 [SR] Verify complete"));
    [Fact] public void Damaged_windows_files_are_named_once()
    {
        var r = SfcLog.Read("x [SR] Verify complete\nx [SR] Cannot verify component files for Foo\nx [SR] Cannot repair member file [l:14{7}]\"url.dll\" of Microsoft-Windows-IE, Version = 6\nx [SR] Cannot repair member file [l:14{7}]\"url.dll\" of Microsoft-Windows-IE, Version = 6\nx [SR] Repairing corrupted file [ml:520{260},l:36{18}]\"\\??\\C:\\Windows\\inf\"[l:18{9}]\"netnb.inf\" from store\nx other \"no.dll\" Cannot repair");
        Assert.True(r.Finished); Assert.Equal(["Foo", "url.dll", @"C:\Windows\inf\netnb.inf"], r.Damaged);
    }
    [Fact] public void Damage_the_way_windows_11_writes_it()
    {
        var r = SfcLog.Read("""
            2026-12-24 03:40:06, Info                  CSI    00000090 Hashes for file member [l:8]'clip.exe' do not match.
            2026-12-24 03:40:06, Info                  CSI    00000091 [SR] Repairing file \??\C:\Windows\System32\\clip.exe from store
            2026-12-24 03:40:07, Info                  CSI    00000092 [SR] Verify complete
            2026-12-24 03:40:07, Info                  CSI    00000093 [SR] Verifying 100 components
            2026-12-24 03:40:07, Info                  CSI    00000094 [SR] Beginning Verify and Repair transaction
            """);
        Assert.Equal([@"C:\Windows\System32\clip.exe"], r.Damaged);
    }
    [Fact] public void A_note_it_does_not_know_never_counts_as_clean() => Assert.Equal(["Something new about x.dll"], SfcLog.Read("CSI 1 [SR] Verify complete\nCSI 2 [SR] Something new about x.dll").Damaged);
    [Fact] public void A_check_that_did_not_finish_is_not_clean() => Assert.Equal((false, 0), Sfc("Info CSI 1 [SR] Verifying 100 components"));
    static (bool, int) Sfc(string s) => (SfcLog.Read(s).Finished, SfcLog.Read(s).Damaged.Count);

    [Theory] [InlineData("HashMismatch", false, false, Verdict.Changed)] [InlineData("Valid", true, true, Verdict.Good)] [InlineData("NotSigned", true, true, Verdict.Unknown)] [InlineData("NotSigned", true, false, Verdict.Unsigned)]
    [InlineData("NotSigned", false, true, Verdict.Unsigned)] [InlineData("NotTrusted", false, false, Verdict.Unsigned)] [InlineData("UnknownError", true, true, Verdict.Unsigned)]
    public void What_a_signature_says(string status, bool windowsFile, bool saysMicrosoft, Verdict v) => Assert.Equal(v, Signature.Judge(status, windowsFile, saysMicrosoft));

    [Theory] [InlineData("Verification 12% complete.", 12)] [InlineData("La vérification 100 % est terminée.", 100)] [InlineData("Beginning system scan.", null)]
    public void Progress_in_any_language(string line, int? percent) => Assert.Equal(percent, SfcLog.Percent(line));

    [Theory] [InlineData("\"C:\\Windows\\a b.exe\" -x", "C:\\Windows\\a b.exe")] [InlineData("C:\\Windows\\system32\\svchost.exe -k netsvcs", "C:\\Windows\\system32\\svchost.exe")] [InlineData("C:\\Windows\\System32\\x.dll,Run", "C:\\Windows\\System32\\x.dll,Run")]
    public void The_program_in_a_command(string cmd, string exe) => Assert.Equal(exe, WindowsNames.Exe(cmd));

    [Fact] public void A_task_in_plain_words()
    {
        var x = "<?xml version=\"1.0\" encoding=\"UTF-16\"?><Task xmlns=\"http://schemas.microsoft.com/windows/2004/02/mit/task\"><RegistrationInfo><Description>Cleans up</Description></RegistrationInfo><Triggers><LogonTrigger><Enabled>false</Enabled></LogonTrigger></Triggers><Settings><Enabled>true</Enabled></Settings></Task>";
        Assert.Equal(("Cleans up", true), WindowsNames.Task(x));
        Assert.Equal(("Cleans up", false), WindowsNames.Task(x.Replace("<Settings><Enabled>true", "<Settings><Enabled>false")));
        Assert.Equal(("", true), WindowsNames.Task("not a task"));
    }

    [Theory] [InlineData(0, "Scanning C:\\x found no threats.", false)] [InlineData(2, "Threat                  : Virus:DOS/EICAR_Test_File", true)] [InlineData(2, "CmdTool: Failed with hr = 0x80508023", null)] [InlineData(0, "found 1 threats.\nThreat : A", true)]
    public void What_defender_says(int code, string text, bool? threat) => Assert.Equal(threat, Signature.Threat(code, text));
}
