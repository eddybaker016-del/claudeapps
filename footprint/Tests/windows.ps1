# Installs real programs on a throwaway Windows machine and checks what Footprint saw, removed and put back.
# Never run this on your own PC.
param([Parameter(Mandatory)][string]$Exe)
$ErrorActionPreference = 'Stop'
if (-not $env:GITHUB_ACTIONS) { throw 'Only for the throwaway test machine' }
$dl = "$env:USERPROFILE\Downloads"; New-Item -ItemType Directory -Force $dl | Out-Null
$env:FOOTPRINT_INSTALLERS = 'C:\Installers'
$log = "$env:RUNNER_TEMP\watch.log"
$fail = 0
function Check($what, $ok) { if ($ok) { "ok    $what" } else { "FAIL  $what"; $script:fail++ } }
function Until($sec, $test) { for ($i = 0; $i -lt $sec; $i++) { if (& $test) { return $true }; Start-Sleep 1 }; $false }
function Log() { $s = [IO.File]::Open($log, 'Open', 'Read', 'ReadWrite'); try { (New-Object IO.StreamReader $s).ReadToEnd() } finally { $s.Close() } }

gh release download -R notepad-plus-plus/notepad-plus-plus -p 'npp.*.Installer.x64.exe' -D $dl
gh release download -R jgm/pandoc -p '*-windows-x86_64.msi' -D $dl
$npp = Get-Item "$dl\npp.*.exe"; $msi = Get-Item "$dl\pandoc*.msi"

$w = Start-Process $Exe 'watch', '--verbose' -PassThru -NoNewWindow -RedirectStandardOutput $log -RedirectStandardError "$log.err"
Check 'watching' (Until 90 { (Log) -match 'Watching' })
Start-Sleep 2

Start-Process $npp.FullName '/S' -Wait
Check 'setup exe noticed' (Until 90 { (Log) -match 'Installed: Notepad\+\+' })
$show = & $Exe show 'Notepad++'
"$($show.Count) things from Notepad++"; $show | Select-Object -First 15
Check 'its exe'       ($show -match 'File +C:\\Program Files\\Notepad\+\+\\notepad\+\+\.exe')
Check 'its DLLs'      ($show -match '^Dll .*\.dll')
Check 'its registry'  ($show -match '^Registry .*\\Uninstall\\Notepad\+\+')
$real = (Get-ChildItem 'C:\Program Files\Notepad++' -Recurse -File).Count
$seen = ($show -match 'C:\\Program Files\\Notepad\+\+\\').Count
Check "every file seen ($seen of $real)" ($seen -eq $real)
Check 'setup kept'    (Test-Path "C:\Installers\$($npp.Name)")

Start-Process msiexec.exe "/i `"$($msi.FullName)`" /qn ALLUSERS=1" -Wait
Check 'msi noticed' (Until 90 { (Log) -match 'Installed: Pandoc' })
Check 'msi files'   ((& $Exe show 'Pandoc') -match 'pandoc\.exe')
Check 'msi kept'    (Test-Path "C:\Installers\$($msi.Name)")

'mine' | Set-Content 'C:\Program Files\Notepad++\mine.txt'
Check 'file added by hand' (Until 30 { (& $Exe find mine.txt) -match 'Notepad\+\+.*mine\.txt.*\[You' })

& $Exe uninstall 'Notepad++' --silent --yes
Check 'own uninstaller ran' (-not (Test-Path 'C:\Program Files\Notepad++\notepad++.exe'))
Check 'my file survived'    (Test-Path 'C:\Program Files\Notepad++\mine.txt')
Check 'settings removed'    (-not (Test-Path "$env:APPDATA\Notepad++"))

# A setup that leaves everything behind: file, DLL, registry, service, startup entry and task.
$setup = "$dl\demo-setup.exe"
Copy-Item "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" $setup
@'
New-Item -ItemType Directory 'C:\Program Files\DemoApp\sub' | Out-Null
Copy-Item C:\Windows\System32\where.exe 'C:\Program Files\DemoApp\demo.exe'
Copy-Item C:\Windows\System32\version.dll 'C:\Program Files\DemoApp\sub\demo.dll'
New-Item HKLM:\Software\DemoApp\Deep -Force | Out-Null
Set-ItemProperty HKLM:\Software\DemoApp\Deep Answer 42
sc.exe create DemoSvc binPath= 'C:\Program Files\DemoApp\demo.exe' start= demand
reg.exe add HKCU\Software\Microsoft\Windows\CurrentVersion\Run /v DemoApp /d 'C:\Program Files\DemoApp\demo.exe' /f
schtasks.exe /Create /TN DemoTask /TR 'C:\Program Files\DemoApp\demo.exe' /SC DAILY /F
'@ | Set-Content "$dl\demo.ps1"
Start-Process $setup "-NoProfile -ExecutionPolicy Bypass -File `"$dl\demo.ps1`"" -Wait
Check 'demo noticed' (Until 60 { (Test-Path 'C:\Program Files\DemoApp') -and ((& $Exe find DemoApp) -match 'demo\.dll') })
$name = ((& $Exe find 'sub\demo.dll') -split ': ')[0]
$show = & $Exe show $name; $show
foreach ($k in 'File', 'Dll', 'Registry', 'Service', 'Startup', 'Task') { Check "found $k" ($show -match "^$k ") }
function There() { @((Test-Path 'C:\Program Files\DemoApp\sub\demo.dll'), (Test-Path HKLM:\Software\DemoApp\Deep), (Test-Path HKLM:\SYSTEM\CurrentControlSet\Services\DemoSvc),
    [bool](Get-ItemProperty HKCU:\Software\Microsoft\Windows\CurrentVersion\Run -ErrorAction SilentlyContinue).DemoApp, (Test-Path C:\Windows\System32\Tasks\DemoTask)) }
Check 'all there before' ((There) -notcontains $false)
$out = & $Exe uninstall $name --leftovers-only --yes; $out
Check 'all gone'         ((There) -notcontains $true)
Check 'empty folder gone' (-not (Test-Path 'C:\Program Files\DemoApp'))
if (-not ($out -match 'Backup: ')) { 'No backup was made, stopping here'; Get-Content "$log.err"; exit 1 }
$backup = Split-Path (($out -match 'Backup: ') -replace '.*Backup: ', '')[0] -Leaf
& $Exe restore $backup
Check 'all put back'     ((There) -notcontains $false)
Check 'value put back'   ((Get-ItemProperty HKLM:\Software\DemoApp\Deep).Answer -eq 42)

Check 'still running' (-not $w.HasExited)
Stop-Process $w -Force -ErrorAction SilentlyContinue
& $Exe list
(Log) -split "`n" | Where-Object { $_ -notmatch '^  ' }
Get-Content "$log.err"
if ($fail) { "$fail failed"; exit 1 }
'Engine good'
exit 0
