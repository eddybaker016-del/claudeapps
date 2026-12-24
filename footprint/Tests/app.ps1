# Installs the app like a person would, opens every page, and checks it starts by itself. Only for the throwaway test machine.
param([Parameter(Mandatory)][string]$Setup)
$ErrorActionPreference = 'Stop'
if (-not $env:GITHUB_ACTIONS) { throw 'Only for the throwaway test machine' }
$fail = 0
function Check($what, $ok) { if ($ok) { "ok    $what" } else { "FAIL  $what"; $script:fail++ } }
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
Check 'every page opens' ($p.ExitCode -eq 0 -and (Get-Content "$pics\pages.txt").Count -eq 14)
Check 'recorded programs are shown' ((Get-Content "$pics\pages.txt") -match '^home: .*\| [1-9]\d* programs, [1-9]\d* alerts')
Check 'their files are shown'       ((Get-Content "$pics\pages.txt") -match '^program: .*, [1-9]\d* rows')
# Small copies in the log, so the look can be checked without downloading anything.
Add-Type -AssemblyName System.Drawing
foreach ($n in 'home', 'programs', 'program', 'alerts') {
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
