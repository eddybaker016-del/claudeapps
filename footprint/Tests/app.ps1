# Installs the app like a person would, opens every page, and checks it starts by itself. Only for the throwaway test machine.
param([Parameter(Mandatory)][string]$Setup)
$ErrorActionPreference = 'Stop'
if (-not $env:GITHUB_ACTIONS) { throw 'Only for the throwaway test machine' }
$fail = 0
function Check($what, $ok) { if ($ok) { "ok    $what" } else { "FAIL  $what"; $script:fail++ } }
# Records of version 0.1, which must come along for viewing. The file exists, because what is gone from the PC is taken off the lists.
New-Item -ItemType Directory -Force C:\ProgramData\Footprint | Out-Null
Remove-Item C:\ProgramData\Footprint\records.db* -Force -ErrorAction SilentlyContinue
@'
import sqlite3
c = sqlite3.connect(r'C:\ProgramData\Footprint\footprint.db')
c.executescript(r'''
CREATE TABLE program(id INTEGER PRIMARY KEY, parent INTEGER, kind INT, name TEXT, folder TEXT, addedBy TEXT, at TEXT, installer TEXT, ukey TEXT, ucmd TEXT, complete INT);
CREATE TABLE item(program INTEGER, kind INT, path TEXT, addedBy TEXT, at TEXT, replaced INT);
CREATE TABLE history(at TEXT, program TEXT, what TEXT); CREATE TABLE setting(name TEXT, value TEXT);
CREATE TABLE net(exe TEXT, month TEXT, bytes INT); CREATE TABLE download(path TEXT, url TEXT, at TEXT, bytes INT);
INSERT INTO program VALUES(1,NULL,0,'FromVersionOne','C:\Was','You','2026-12-20T10:00:00.0000000Z','','','',1);
INSERT INTO item VALUES(1,0,'C:\Windows\notepad.exe','You','2026-12-20T10:00:00.0000000Z',0);
''')
c.commit(); c.close()
'@ | python -
Start-Process $Setup '/VERYSILENT', '/SUPPRESSMSGBOXES' -Wait
$app = 'C:\Program Files\Footprint\Footprint.exe'
Check 'installed' (Test-Path $app)
Check 'starts with Windows' ((schtasks.exe /Query /TN Footprint /XML) -match 'HighestAvailable')
Check 'and never times out' ((schtasks.exe /Query /TN Footprint /XML) -match 'PT0S')
Start-Sleep 12
$one = Get-Process Footprint -ErrorAction SilentlyContinue
Check 'runs in the background after a silent install' ([bool]$one)
Start-Process $Setup '/VERYSILENT', '/SUPPRESSMSGBOXES' -Wait
Start-Sleep 12
$two = Get-Process Footprint -ErrorAction SilentlyContinue
Check 'installing over a running copy restarts it' ($two -and $two.Id -ne $one.Id)
Check 'its records are closed to others' (-not ((Get-Acl C:\ProgramData\Footprint).Access | Where-Object { $_.IdentityReference -match 'Users|Everyone' }))
Check 'records of version 0.1 came along' ((& "$PWD\cli\footprint-cli.exe" list) -match 'FromVersionOne.*old records')
$cpu = $two.CPU; Start-Sleep 10; $two.Refresh()
"memory $([int]($two.WorkingSet64 / 1MB)) MB, processor $([math]::Round($two.CPU - $cpu, 1)) s in 10 s"
# Install something while the app itself is watching from the tray.
@'
New-Item -ItemType Directory 'C:\Program Files\DemoTwo' | Out-Null
Copy-Item C:\Windows\System32\where.exe 'C:\Program Files\DemoTwo\two.exe'
reg.exe add HKCU\Software\Microsoft\Windows\CurrentVersion\Run /v DemoTwo /d 'C:\Program Files\DemoTwo\two.exe' /f
'@ | Set-Content "$env:USERPROFILE\Downloads\two.ps1"
Start-Process "$env:USERPROFILE\Downloads\demo-setup.exe" "-NoProfile -ExecutionPolicy Bypass -File `"$env:USERPROFILE\Downloads\two.ps1`"" -Wait
$seen = $false
for ($i = 0; $i -lt 60 -and -not $seen; $i++) { Start-Sleep 1; $seen = [bool]((& "$PWD\cli\footprint-cli.exe" find 'Run\DemoTwo') -match 'DemoTwo') }
Check 'the app sees an install by itself' $seen
Get-Process Footprint -ErrorAction SilentlyContinue | Stop-Process -Force
Start-Sleep 2
$pics = "$env:RUNNER_TEMP\pages"
$p = Start-Process $app '--smoke', $pics -PassThru
if (-not $p.WaitForExit(120000)) { $p.Kill(); Check 'finished in time' $false }
Get-Content "$pics\pages.txt" -ErrorAction SilentlyContinue
Check 'every page opens' ($p.ExitCode -eq 0 -and (Get-Content "$pics\pages.txt").Count -eq 13)
Check 'recorded programs are shown' ((Get-Content "$pics\pages.txt") -match '^home: .*\| [1-9]\d* programs, [1-9]\d* alerts')
Check 'their files are shown'       ((Get-Content "$pics\pages.txt") -match '^program: .*, [1-9]\d* rows')
# Small copies in the log, so the look can be checked without downloading anything.
Add-Type -AssemblyName System.Drawing
foreach ($n in 'home', 'programs', 'program', 'windows') {
    if (-not (Test-Path "$pics\$n.png")) { continue }
    $i = [Drawing.Image]::FromFile("$pics\$n.png"); $b = New-Object Drawing.Bitmap $i, ([int]($i.Width * 0.6)), ([int]($i.Height * 0.6))
    $m = New-Object IO.MemoryStream; $b.Save($m, [Drawing.Imaging.ImageFormat]::Jpeg)
    "PICTURE $n $([Convert]::ToBase64String($m.ToArray()))"
}
Start-Process 'C:\Program Files\Footprint\unins000.exe' '/VERYSILENT', '/SUPPRESSMSGBOXES' -Wait
Start-Sleep 3
Check 'uninstalls cleanly' (-not (Test-Path $app))
if ($fail) { exit 1 }
'All good'
exit 0
