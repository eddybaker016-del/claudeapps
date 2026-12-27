# Installs the app like a person would, over the version before the change, opens every page, and tries its daily task. Only for the throwaway test machine.
param([Parameter(Mandatory)][string]$Setup)
$ErrorActionPreference = 'Stop'
if (-not $env:GITHUB_ACTIONS) { throw 'Only for the throwaway test machine' }
$fail = 0
function Check($what, $ok) { if ($ok) { "ok    $what" } else { "FAIL  $what"; $script:fail++ } }
$app = 'C:\Program Files\Footprint\Footprint.exe'; $data = 'C:\ProgramData\Footprint'

# What the version before leaves: a copy that never stops, a page, a task at sign-in, and Windows recording for it.
New-Item -ItemType Directory -Force 'C:\Program Files\Footprint\ui', "$data\Backups\old" | Out-Null
'old' | Set-Content 'C:\Program Files\Footprint\ui\windows.js'; 'records' | Set-Content "$data\records.db"; 'backup' | Set-Content "$data\Backups\old\file.txt"
schtasks.exe /Create /TN Footprint /SC ONLOGON /TR "$app --tray" /F | Out-Null
logman.exe start Footprint-Files -p Microsoft-Windows-Kernel-File -ets | Out-Null

Start-Process $Setup '/VERYSILENT', '/SUPPRESSMSGBOXES' -Wait
Check 'installed' (Test-Path $app)
$task = schtasks.exe /Query /TN Footprint /XML | Out-String
Check 'one daily task that stops by itself' ($task -match '--check' -and $task -match 'CalendarTrigger' -and $task -match 'StartWhenAvailable' -and $task -notmatch 'LogonTrigger|--tray')
Check 'nothing keeps running' (-not (Get-Process Footprint -ErrorAction SilentlyContinue))
Check 'the old recording stopped' (-not ((logman.exe query -ets | Out-String) -match 'Footprint'))
Check 'old pages are gone' (-not (Test-Path 'C:\Program Files\Footprint\ui\windows.js'))
Check 'old records and backups stay' ((Test-Path "$data\records.db") -and (Test-Path "$data\Backups\old\file.txt"))

$pics = "$env:RUNNER_TEMP\pages"
$p = Start-Process $app '--smoke', $pics -PassThru
if (-not $p.WaitForExit(600000)) { $p.Kill(); Check 'finished in time' $false }
Get-Content "$pics\pages.txt" -ErrorAction SilentlyContinue
Check 'every page opens' ($p.ExitCode -eq 0 -and @(Get-Content "$pics\pages.txt" | Select-String '\| ok \|').Count -eq 7)
Check 'the window opens compact, with its own title strip' ([bool](Select-String '^window: .*inside \{Width=980, Height=660\}.*strip drag' "$pics\pages.txt"))
Check 'what it remembers is closed to others' (-not ((Get-Acl $data).Access | Where-Object { $_.IdentityReference -match 'Users|Everyone' }))

# Automatic cleaning is off until the person turns it on.
$junk = "$env:LOCALAPPDATA\Temp\fp-auto.bin"; [IO.File]::WriteAllBytes($junk, (New-Object byte[] 3MB)); $f = Get-Item $junk; $f.CreationTime = $f.LastWriteTime = (Get-Date).AddDays(-9)
'{"Weekly":false}' | Set-Content "$data\state.json"
Start-Process $app '--check' -Wait
Check 'cleans nothing by itself unless asked' (Test-Path $junk)
'{"Weekly":false,"AutoWeek":true}' | Set-Content "$data\state.json"
schtasks.exe /Run /TN Footprint | Out-Null
for ($i = 0; $i -lt 120 -and ((Test-Path $junk) -or (Get-Process Footprint -ErrorAction SilentlyContinue)); $i++) { Start-Sleep 1 }
Check 'the task cleans when asked' (-not (Test-Path $junk))
Check 'and stops' (-not (Get-Process Footprint -ErrorAction SilentlyContinue))
Check 'and remembers it' ([bool](Get-Content "$data\state.json" | ConvertFrom-Json).AutoCleaned)

# Small copies in the log, so the look can be checked without downloading anything.
Add-Type -AssemblyName System.Drawing
foreach ($n in 'window', 'cleanup', 'cleanup-big', 'update', 'computer', 'apps', 'startup') {
    if (-not (Test-Path "$pics\$n.png")) { continue }
    $i = [Drawing.Image]::FromFile("$pics\$n.png"); $b = New-Object Drawing.Bitmap $i, ([int]($i.Width * 0.6)), ([int]($i.Height * 0.6))
    $m = New-Object IO.MemoryStream; $b.Save($m, [Drawing.Imaging.ImageFormat]::Jpeg)
    "PICTURE $n $([Convert]::ToBase64String($m.ToArray()))"
}
Start-Process 'C:\Program Files\Footprint\unins000.exe' '/VERYSILENT', '/SUPPRESSMSGBOXES' -Wait
Start-Sleep 3
Check 'uninstalls cleanly' (-not (Test-Path $app) -and -not (schtasks.exe /Query /TN Footprint 2>$null))
if ($fail) { exit 1 }
'All good'
exit 0
