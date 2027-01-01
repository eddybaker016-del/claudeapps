# Puts junk and things that must stay next to each other on a throwaway Windows machine, cleans, and looks at what is left.
# Never run this on your own PC.
param([Parameter(Mandatory)][string]$Exe)
$ErrorActionPreference = 'Continue' # one thing going wrong should not hide the rest
if (-not $env:GITHUB_ACTIONS) { throw 'Only for the throwaway test machine' }
$fail = 0
function Check($what, $ok) { if ($ok) { "ok    $what" } else { "FAIL  $what"; $script:fail++ } }
function Ask() {
    $t = & $Exe @args 2>"$env:RUNNER_TEMP\err.txt"
    if ($LASTEXITCODE) { [Console]::WriteLine("FAIL  footprint-cli $args"); [Console]::WriteLine((Get-Content "$env:RUNNER_TEMP\err.txt" -Raw)); $script:fail++; return }
    $t | Out-String | ConvertFrom-Json
}
# A file with some size and an age in days.
function Put($path, $days = 30, $kb = 200) {
    New-Item -ItemType Directory -Force (Split-Path $path) | Out-Null
    $b = New-Object byte[] ($kb * 1KB); (New-Object Random).NextBytes($b); [IO.File]::WriteAllBytes($path, $b)
    $f = Get-Item -LiteralPath $path -Force; $f.CreationTime = $f.LastWriteTime = (Get-Date).AddDays(-$days)
}
function Age($dir) { Get-ChildItem -LiteralPath $dir -Recurse -Directory -Force | ForEach-Object { $_.CreationTime = $_.LastWriteTime = (Get-Date).AddDays(-30) }; $d = Get-Item -LiteralPath $dir; $d.CreationTime = $d.LastWriteTime = (Get-Date).AddDays(-30) }
function Item($id) { Ask scan | Where-Object id -eq $id }
$local = $env:LOCALAPPDATA; $roam = $env:APPDATA; $me = $env:USERPROFILE; $temp = "$local\Temp"

'--- junk'
Put C:\Precious\keep.txt
Put "$temp\fp-old.bin" 30 5000
Put "$temp\fp-new.bin" 0
Put "$temp\fp-olddir\sub\a.tmp"; Set-ItemProperty "$temp\fp-olddir\sub\a.tmp" IsReadOnly $true; Age "$temp\fp-olddir"
Put "$temp\fp-setup\old.cab"; Put "$temp\fp-setup\new.log" 0
Put "$temp\fp-links\x.tmp"; cmd /c mklink /J "$temp\fp-links\out" C:\Precious | Out-Null; Age "$temp\fp-links"
cmd /c mklink /J "$temp\fp-link" C:\Precious | Out-Null
Put C:\Windows\Temp\fp-old.bin
$chrome = "$local\Google\Chrome\User Data\Default"
Put "$chrome\Cache\Cache_Data\f_1"; Put "$chrome\Code Cache\js\x"; Put "$chrome\Bookmarks" 30 1; Put "$chrome\Login Data" 30 1; Put "$chrome\History" 30 90; Put "$chrome\Network\Cookies" 30 30
Put "$roam\discord\Cache\Cache_Data\f_1"; Put "$roam\discord\settings.json" 30 1
Put C:\Windows\SoftwareDistribution\Download\fp\update.cab 1 900
Put C:\ProgramData\Microsoft\Windows\WER\ReportArchive\fp\Report.wer; Put "$local\CrashDumps\fp.dmp"
Put 'C:\Windows.old\Windows\System32\old.dll'; Put 'C:\Windows.old\Users\Old\Documents\letter.txt'
cmd /c mklink /J 'C:\Windows.old\Documents and Settings' C:\Precious | Out-Null
Set-ItemProperty 'C:\Windows.old\Windows\System32\old.dll' IsReadOnly $true
icacls 'C:\Windows.old\Windows' /setowner 'NT SERVICE\TrustedInstaller' /T /Q | Out-Null
icacls 'C:\Windows.old\Windows' /inheritance:r /grant 'NT SERVICE\TrustedInstaller:(OI)(CI)F' /Q | Out-Null
Put 'C:\$Windows.~BT\Sources\install.log'
@'
import sqlite3, os
d = os.path.join(os.environ['APPDATA'], 'Mozilla', 'Firefox', 'Profiles', 'x.default'); os.makedirs(d, exist_ok=True)
c = sqlite3.connect(os.path.join(d, 'places.sqlite'))
c.executescript("""CREATE TABLE moz_places(id INTEGER PRIMARY KEY, url TEXT, foreign_count INT); CREATE TABLE moz_historyvisits(id INTEGER); CREATE TABLE moz_inputhistory(id INTEGER);
INSERT INTO moz_places VALUES(1,'https://visited.example',0),(2,'https://bookmark.example',1); INSERT INTO moz_historyvisits VALUES(1);""")
c.commit(); c.close()
'@ | python -
Put "$local\Mozilla\Firefox\Profiles\x.default\cache2\entries\A1"
New-Item -ItemType Directory -Force "$roam\vlc" | Out-Null
"[General]", "volume=100", "[RecentsMRL]", "list=file:///C:/a.mp4, file:///C:/b.mp4", "times=0, 5", "[Other]", "x=1" | Set-Content "$roam\vlc\vlc-qt-interface.ini"
New-Item -Force HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\RunMRU | Set-ItemProperty -Name a -Value 'cmd\1'
$appsBefore = @(Ask apps).id
$svc = (Get-Service wuauserv).StartType

$scan = Ask scan
$scan | Format-Table id, bytes, count, safe, on -AutoSize | Out-String
Check 'every kind is listed' ($scan.Count -eq 12)
Check 'only safe things are ticked' (-not ($scan | Where-Object { $_.on -and -not $_.safe }))
Check 'Windows.old has a size' ((Item old).bytes -ge 400KB)
Check 'VLC and the Run box are counted' ((Item recent).count -ge 3)

'--- safe things, while Chrome is open'
New-Item -ItemType Directory -Force C:\FakeBrowser | Out-Null
Copy-Item "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" C:\FakeBrowser\chrome.exe
$open = Start-Process C:\FakeBrowser\chrome.exe '-NoProfile -Command Start-Sleep 600' -PassThru
Start-Sleep 2
$r = Ask clean temp cache wu wer; $r | ConvertTo-Json -Depth 4
Check 'says how much' ($r.freed -gt 6MB)
Check 'Chrome was skipped with a reason' ($r.skipped | Where-Object { $_.name -eq 'Chrome cache' -and $_.why -match 'Chrome is' })
Check 'and left alone' (Test-Path "$chrome\Cache\Cache_Data\f_1")
Stop-Process $open -Force; Start-Sleep 1
$null = Ask clean cache
Check 'old temp file gone' (-not (Test-Path "$temp\fp-old.bin"))
Check 'old temp folder gone, also what was read-only' (-not (Test-Path "$temp\fp-olddir"))
Check 'Windows temp file gone' (-not (Test-Path C:\Windows\Temp\fp-old.bin))
Check 'new temp file stays' (Test-Path "$temp\fp-new.bin")
Check 'a setup that is still busy keeps everything' ((Test-Path "$temp\fp-setup\old.cab") -and (Test-Path "$temp\fp-setup\new.log"))
Check 'links are not followed' (Test-Path C:\Precious\keep.txt)
Check 'browser caches gone' (-not (Test-Path "$chrome\Cache\Cache_Data\f_1") -and -not (Test-Path "$roam\discord\Cache\Cache_Data\f_1") -and -not (Test-Path "$local\Mozilla\Firefox\Profiles\x.default\cache2\entries\A1"))
Check 'bookmarks, passwords, history and settings stay' ((Test-Path "$chrome\Bookmarks") -and (Test-Path "$chrome\Login Data") -and (Test-Path "$chrome\History") -and (Test-Path "$roam\discord\settings.json"))
if ($r.skipped | Where-Object name -match 'Windows Update') { 'note  this machine waits for a restart, so its update downloads were rightly left alone' }
else { Check 'update downloads gone' (-not (Test-Path C:\Windows\SoftwareDistribution\Download\fp)) }
Check 'crash files gone' (-not (Test-Path "$local\CrashDumps\fp.dmp") -and -not (Test-Path C:\ProgramData\Microsoft\Windows\WER\ReportArchive\fp))

'--- your choice'
$sw = [Diagnostics.Stopwatch]::StartNew()
$r = Ask clean old bt history cookies recent; $r | ConvertTo-Json -Depth 4; "took $([int]$sw.Elapsed.TotalSeconds) s"
# The Firefox of GitHub's machine sometimes updates itself in the background, and is then rightly left alone: clean again once it is done.
$again = $r
for ($i = 0; $i -lt 8 -and ($again.skipped | Where-Object name -eq 'Firefox history'); $i++) {
    'note  Firefox was running: {0}' -f ((Get-CimInstance Win32_Process -Filter "Name='firefox.exe'").CommandLine -join ' | ')
    Start-Sleep 15; $again = Ask clean history
}
if ($r.skipped | Where-Object why -match 'Restart the PC') { 'note  this machine waits for a restart, so Windows.old was rightly left alone' }
else {
    Check 'Windows.old gone' (-not (Test-Path C:\Windows.old))
    Check 'upgrade folder gone' (-not (Test-Path 'C:\$Windows.~BT'))
}
Check 'what a link in Windows.old points to stays' (Test-Path C:\Precious\keep.txt)
Check 'Disk Cleanup setting was put back' (-not (Get-ItemProperty 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Explorer\VolumeCaches\*' | Where-Object StateFlags0077))
Check 'history and cookies gone' (-not (Test-Path "$chrome\History") -and -not (Test-Path "$chrome\Network\Cookies"))
Check 'bookmarks and passwords stay' ((Test-Path "$chrome\Bookmarks") -and (Test-Path "$chrome\Login Data"))
$urls = "import sqlite3,os; print([r[0] for r in sqlite3.connect(os.path.join(os.environ['APPDATA'],'Mozilla','Firefox','Profiles','x.default','places.sqlite')).execute('select url from moz_places')])" | python -
Check 'Firefox keeps its bookmark only' ($urls -match 'bookmark' -and $urls -notmatch 'visited')
$vlc = Get-Content "$roam\vlc\vlc-qt-interface.ini" -Raw
Check 'VLC forgets the videos and keeps its settings' ($vlc -notmatch 'a\.mp4' -and $vlc -match 'volume=100' -and $vlc -match 'x=1')
Check 'nothing recent left' ((Item recent).count -eq 0)

'--- your own files'
$doc = "$me\Documents"; New-Item -ItemType Directory -Force $doc, C:\Films, C:\SomeGame | Out-Null
fsutil file createnew "$doc\big one.iso" 600000000 | Out-Null
fsutil file createnew C:\Films\film.mkv 700000000 | Out-Null
fsutil file createnew C:\SomeGame\data.bin 800000000 | Out-Null
Copy-Item C:\Windows\System32\where.exe C:\SomeGame\game.exe; Copy-Item C:\Windows\System32\version.dll C:\SomeGame\version.dll
$big = @((Ask big)); $big | Format-Table id, bytes, fits -AutoSize | Out-String -Width 200
Check 'big files are found' (($big.id -contains "$doc\big one.iso") -and ($big.id -contains 'C:\Films\film.mkv'))
Check 'not those of games, Windows or programs' (-not ($big.id -match 'SomeGame|C:\\Windows|Program Files|ProgramData|AppData'))
& $Exe delete --big "$doc\big one.iso"; Check 'deleted' ($LASTEXITCODE -eq 0 -and -not (Test-Path "$doc\big one.iso"))
Check 'to the Recycle Bin' ((Item bin).bytes -ge 600000000)
& $Exe delete --big C:\Windows\notepad.exe 2>$null; Check 'only what it found can be deleted' ($LASTEXITCODE -ne 0 -and (Test-Path C:\Windows\notepad.exe))

$bit = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\BitBucket\Volume\' + ((mountvol C: /L).Trim() -replace '^.*Volume|\\$')
$was = (Get-ItemProperty $bit -ErrorAction SilentlyContinue).MaxCapacity; "the bin holds $was MB"
New-Item -Force $bit | Out-Null; Set-ItemProperty $bit MaxCapacity 100 -Type DWord; Set-ItemProperty $bit NukeOnDelete 0 -Type DWord
Check 'too big for the bin is seen' (-not (@(Ask big) | Where-Object id -eq 'C:\Films\film.mkv').fits)
& $Exe delete --big C:\Films\film.mkv 2>$null; Check 'and refused without a clear yes' ($LASTEXITCODE -ne 0 -and (Test-Path C:\Films\film.mkv))
& $Exe delete --big --gone C:\Films\film.mkv; Check 'and gone with it' ($LASTEXITCODE -eq 0 -and -not (Test-Path C:\Films\film.mkv))
Set-ItemProperty $bit MaxCapacity 20000 -Type DWord

Put "$me\Pictures\trip.jpg" 50 900; Copy-Item "$me\Pictures\trip.jpg" C:\Films\copy.jpg; Copy-Item "$me\Pictures\trip.jpg" "$me\Desktop\again.jpg" -Force
cmd /c mklink /H C:\Films\hard.jpg "$me\Pictures\trip.jpg" | Out-Null
$l = 'C:\Films\copy.jpg', "$me\Desktop\again.jpg", "$me\Pictures\trip.jpg", 'C:\Films\hard.jpg'
$g = @(Ask twice | Where-Object { $_.id -in $l }); $g | Format-Table id, group -AutoSize | Out-String -Width 200
Check 'copies are found, a second name of the same file is not a copy' ($g.Count -eq 3 -and @($g.group | Select-Object -Unique).Count -eq 1)
& $Exe delete @($g.id) 2>$null; Check 'all copies at once is refused' ($LASTEXITCODE -ne 0 -and @($g.id | Where-Object { Test-Path $_ }).Count -eq 3)
$two = @($g.id | Select-Object -First 2); & $Exe delete @two; Check 'one copy stays' ($LASTEXITCODE -eq 0 -and @($g.id | Where-Object { Test-Path $_ }).Count -eq 1)
$null = Ask clean bin
Check 'Recycle Bin empty' ((Item bin).count -eq 0)

'--- apps and updates'
$dl = "$env:RUNNER_TEMP\setup"; New-Item -ItemType Directory -Force $dl | Out-Null
gh release download v8.6.9 -R notepad-plus-plus/notepad-plus-plus -p 'npp.*.Installer.x64.exe' -D $dl
Start-Process (Get-Item "$dl\npp*.exe").FullName '/S' -Wait
$sw.Restart(); $m = Ask measure; "measured in $([int]$sw.Elapsed.TotalSeconds) s"; $m | Format-List | Out-String
Check 'the drive is split up' ($m[0].windows -gt 5GB -and $m[0].apps -gt 1GB -and $m[0].yours -ge 0 -and [math]::Abs($m[0].all - $m[0].windows - $m[0].apps - $m[0].yours - $m[0].clean - $m[0].free) -lt 1MB)
$apps = @(Ask apps); $npp = $apps | Where-Object name -match 'Notepad\+\+'
"$($apps.Count) apps"; $apps | Sort-Object bytes -Descending | Select-Object -First 12 name, bytes, used, memory, cpu, net, site | Format-Table -AutoSize | Out-String -Width 220
Check 'Notepad++ is listed with its size and website' ($npp.bytes -gt 5MB -and $npp.site -match 'notepad-plus-plus')
Check 'no app went missing' (-not ($appsBefore | Where-Object { $_ -notin $apps.id }))
$sw.Restart(); $u = & $Exe updates 2>"$env:RUNNER_TEMP\why.txt" | Out-String; "looked for updates in $([int]$sw.Elapsed.TotalSeconds) s: $(Get-Content "$env:RUNNER_TEMP\why.txt")"; $u
$nu = ($u | ConvertFrom-Json).apps | Where-Object id -eq 'Notepad++.Notepad++'
if (Get-Command winget -ErrorAction SilentlyContinue) {
    Check 'an old Notepad++ has an update' ([bool]$nu)
    & $Exe update 'Notepad++.Notepad++'
    Check 'and it is installed' ([version](Get-Item 'C:\Program Files\Notepad++\notepad++.exe').VersionInfo.ProductVersion -gt [version]'8.6.9')
} else { 'note  no winget on this machine' }
# The person would press its buttons. Here it runs silently.
$key = 'HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\Notepad++'; if (-not (Test-Path $key)) { $key = $key -replace 'SOFTWARE', 'SOFTWARE\WOW6432Node' }
Set-ItemProperty $key UninstallString '"C:\Program Files\Notepad++\uninstall.exe" /S'
Check 'uninstalls' ((& $Exe uninstall ((@(Ask apps) | Where-Object name -match 'Notepad\+\+').id)) -eq 'gone' -and -not (Test-Path 'C:\Program Files\Notepad++\notepad++.exe'))

'--- the computer'
$c = Ask computer; $c | ConvertTo-Json -Depth 5
Check 'parts and live numbers' (($c.parts.what -contains 'Processor') -and ($c.live.name -contains 'Memory') -and $c.windows -match 'Windows')
Ask startup | Format-Table name, on, note -AutoSize | Out-String -Width 200

'--- Windows is still fine'
Check 'Windows Update service as before' ((Get-Service wuauserv).StartType -eq $svc)
$h = dism /English /Online /Cleanup-Image /CheckHealth | Out-String
Check 'Windows reports no damage' ($h -match 'No component store corruption')
Check 'freed space is remembered' ((Ask state).total -gt 600MB)

'--- websites (only to read, a site may refuse robots)'
foreach ($line in Select-String -Path "$PSScriptRoot\..\Core\Apps.cs" -Pattern 'https://[^"]+' -AllMatches) { foreach ($x in $line.Matches.Value) { $code = curl.exe -s -o NUL -L -m 20 -A 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)' -w '%{http_code} %{url_effective}' $x; "$code  <- $x" } }

if ($fail) { "$fail failed"; exit 1 }
'All good'
exit 0
