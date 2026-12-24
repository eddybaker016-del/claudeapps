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
Check 'its exe'       ($show -match 'File +Setup +C:\\Program Files\\Notepad\+\+\\notepad\+\+\.exe')
Check 'its DLLs'      ($show -match '^Dll .*\.dll')
Check 'its registry'  ($show -match '^Registry .*\\Uninstall\\Notepad\+\+')
$real = (Get-ChildItem 'C:\Program Files\Notepad++' -Recurse -File).Count
$seen = ($show -match '^\S+ +Setup +C:\\Program Files\\Notepad\+\+\\').Count
Check "every file seen and proven ($seen of $real)" ($seen -eq $real)
Check 'setup kept'    (Test-Path "C:\Installers\$($npp.Name)")

Start-Process msiexec.exe "/i `"$($msi.FullName)`" /qn ALLUSERS=1" -Wait
Check 'msi noticed' (Until 90 { (Log) -match 'Installed: Pandoc' })
Check 'msi files'   ((& $Exe show 'Pandoc') -match 'pandoc\.exe')
Check 'msi kept'    (Test-Path "C:\Installers\$($msi.Name)")

'mine' | Set-Content 'C:\Program Files\Notepad++\mine.txt'
Check 'file added by hand' (Until 30 { (& $Exe find mine.txt) -match 'Notepad\+\+.*mine\.txt.*\[You' })

# A browser saves a video on the desktop, then you copy it and move the first one. That is one download.
$desk = "$env:USERPROFILE\Desktop"; $vid = 'C:\Videos'; New-Item -ItemType Directory -Force $desk, $vid, C:\FakeBrowser | Out-Null
Copy-Item "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" C:\FakeBrowser\chrome.exe
@"
[IO.File]::WriteAllBytes('$desk\Unconfirmed 7.crdownload', (New-Object byte[] 54321))
Set-Content '$desk\Unconfirmed 7.crdownload' -Stream Zone.Identifier -Value '[ZoneTransfer]','ZoneId=3','HostUrl=https://tube.example/clip'
Move-Item '$desk\Unconfirmed 7.crdownload' '$desk\clip.mp4'
"@ | Set-Content C:\FakeBrowser\save.ps1
function Clip() { @(& $Exe downloads | Where-Object { $_ -match 'tube\.example' }) }
Start-Process C:\FakeBrowser\chrome.exe '-NoProfile -ExecutionPolicy Bypass -File C:\FakeBrowser\save.ps1' -Wait
Check 'a download outside Downloads is seen, with its website' (Until 30 { (Clip) -match 'Desktop\\clip\.mp4  \[https://tube' })
cmd /c copy "$desk\clip.mp4" "$vid\clip.mp4" | Out-Null
Check 'its copy is on the same line' (Until 30 { (Clip) -match 'Desktop\\clip\.mp4 \| C:\\Videos\\clip\.mp4' })
Remove-Item "$vid\clip.mp4"; cmd /c move "$desk\clip.mp4" "$vid\birthday.mp4" | Out-Null
Check 'moved and renamed, it shows its new place' (Until 30 { (Clip) -match ': C:\\Videos\\birthday\.mp4  \[https://tube' })
Clip
Check 'still one download' ((Clip).Count -eq 1)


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
Set-Content 'C:\Program Files\DemoData\yours.txt' new
'@ | Set-Content "$dl\demo.ps1"
# A file that was there first, which the setup writes over.
New-Item -ItemType Directory 'C:\Program Files\DemoData' | Out-Null; 'old' | Set-Content 'C:\Program Files\DemoData\yours.txt'; Start-Sleep 5
Start-Process $setup "-NoProfile -ExecutionPolicy Bypass -File `"$dl\demo.ps1`"" -Wait
Check 'demo noticed' (Until 60 { (Test-Path 'C:\Program Files\DemoApp') -and ((& $Exe find DemoApp) -match 'demo\.dll') })
$name = ((& $Exe find 'sub\demo.dll') -split ': ')[0]
$show = & $Exe show $name; $show
foreach ($k in 'File', 'Dll', 'Registry', 'Service', 'Startup', 'Task') { Check "found $k" ($show -match "^$k +Setup ") }
Check 'file from before is not its own' (-not ($show -match 'Setup +C:\\Program Files\\DemoData'))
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

# Two setups of one company, running at the same moment, each with its own key and entry.
function Pair($n) { @"
Start-Sleep 2
New-Item -ItemType Directory 'C:\Program Files\Vendo\$n' -Force | Out-Null
Copy-Item C:\Windows\System32\where.exe 'C:\Program Files\Vendo\$n\$n.exe'
New-Item 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Vendo$n' -Force | Out-Null
Set-ItemProperty 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Vendo$n' DisplayName 'Vendo $n'
Set-ItemProperty 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\Vendo$n' UninstallString '"C:\Program Files\Vendo\$n\unins000.exe"'
New-Item HKLM:\Software\$n -Force | Out-Null
Start-Sleep 3
"@ | Set-Content "$dl\$n.ps1"; Copy-Item $setup "$dl\$n-setup.exe" -Force; Start-Process "$dl\$n-setup.exe" "-NoProfile -ExecutionPolicy Bypass -File `"$dl\$n.ps1`"" -PassThru }
$a = Pair 'Photon'; $b = Pair 'Videon'; $a, $b | Wait-Process
Check 'two at once noticed' (Until 90 { ((Log) -match 'Installed: Vendo Photon') -and ((Log) -match 'Installed: Vendo Videon') })
$pa = & $Exe show 'Vendo Photon'; $pa
Check 'first has its own things'  (($pa -match 'Photon\.exe') -and ($pa -match 'Setup +HKLM\\Software\\Photon'))
Check 'and none of the other'     (-not ($pa -match 'Videon'))
& $Exe uninstall 'Vendo Photon' --leftovers-only --yes
Check 'only the first is gone'    ((-not (Test-Path 'C:\Program Files\Vendo\Photon')) -and (Test-Path 'C:\Program Files\Vendo\Videon\Videon.exe'))

# A program saves a document on its own and a setting where settings belong.
Copy-Item "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" 'C:\Program Files\Vendo\Videon\editor.exe'
New-Item -ItemType Directory C:\Family, "$env:APPDATA\Videon" -Force | Out-Null
Start-Process 'C:\Program Files\Vendo\Videon\editor.exe' "-NoProfile -Command `"Set-Content C:\Family\letter.docx hi; Set-Content '$env:APPDATA\Videon\set.ini' hi`"" -Wait
Check 'setting recorded'      (Until 30 { (& $Exe find set.ini) -match 'Vendo Videon.*\[Program' })
# The setting was written after the document, so the document was seen too.
Check 'document left alone'   ((Test-Path C:\Family\letter.docx) -and ((Log) -match '30 \d+ C:\\Family\\letter\.docx') -and -not ((& $Exe find letter.docx) -match 'letter'))

# A folder moved in by hand, the way people add addons.
New-Item -ItemType Directory "$dl\Bars" -Force | Out-Null; 'x' | Set-Content "$dl\Bars\Bars.lua"
Move-Item "$dl\Bars" 'C:\Program Files\Vendo\Videon\Bars'
Check 'moved folder seen'     (Until 30 { (& $Exe find Bars.lua) -match 'Vendo Videon.*\[You' })

# The Windows page, on a real Windows.
$t = & $Exe windows files; $t
Check 'Windows folders have sizes' ($t -match '^ *\d{10,} +\d{5,} C:\\Windows$')
$t = & $Exe windows files 'C:\Windows'; $t | Select-Object -First 5
Check 'and open'                   ($t -match 'C:\\Windows\\System32$')
& $Exe windows files 'C:\Users' 2>&1 | Out-Null
Check 'but nothing else does'      ($LASTEXITCODE -ne 0)
foreach ($n in 'apps', 'features', 'services', 'startup', 'tasks', 'updates') { $t = @(& $Exe windows $n); "$n`: $($t.Count)"; $t | Select-Object -First 4; Check "$n are listed" ($LASTEXITCODE -eq 0 -and ($t.Count -gt 0 -or $n -eq 'startup')) }

# The security check. One byte in a signed program is changed, and a file is added that has no signature.
$victim = 'C:\Program Files\Vendo\Videon\signed.exe'
Copy-Item (Get-Process -Id $PID).Path $victim
Check 'the test program is signed' ((Get-AuthenticodeSignature $victim).Status -eq 'Valid')
Check 'signed program recorded'    (Until 30 { (& $Exe find signed.exe) -match 'Videon' })
$t = & $Exe check programs; $t
Check 'a signed program is fine'   (-not ($t -match 'signed\.exe'))
$b = [IO.File]::ReadAllBytes($victim); $b[$b.Length / 2] = $b[$b.Length / 2] -bxor 255; [IO.File]::WriteAllBytes($victim, $b)
$t = & $Exe check programs; $t
Check 'a changed program is found' ($t -match '^changed +.*\\signed\.exe')
Check 'and only that one'          (@($t -match '^changed').Count -eq 1)
# A file of Windows itself is changed too, the way malware would. Both checks must see it.
$own = 'C:\Windows\System32\clip.exe'
takeown.exe /f $own /a | Out-Null; icacls.exe $own /grant '*S-1-5-32-544:F' | Out-Null
$b = [IO.File]::ReadAllBytes($own); $b[$b.Length / 2] = $b[$b.Length / 2] -bxor 255
Move-Item $own 'C:\Windows\Temp\clip.old'; [IO.File]::WriteAllBytes($own, $b)
$took = Measure-Command { $script:t = @(& $Exe check windows) }; $t | Select-Object -Last 40; "took $([int]$took.TotalSeconds) s"
Check 'Windows files are checked'  ($t[-1] -match '^done: [1-9]\d{3,} good')
Check 'a changed Windows file is found' ($t -match '^unknown +.*\\clip\.exe')
Check 'and no false alarm about changed files' (-not ($t -match '^changed'))
$took = Measure-Command { $script:t = @(& $Exe check deep) }; $t; "took $([int]$took.TotalSeconds) s"
Check 'the full Windows check finishes' ($t[-1] -match '^done: ')
Check 'and names the changed file' ($t -match '^changed +C:\\Windows\\System32\\clip\.exe')
Check 'without repairing it'       ([Convert]::ToBase64String([IO.File]::ReadAllBytes($own)) -eq [Convert]::ToBase64String($b))
$t = @(& $Exe check file $victim); $t
Check 'Defender answers or says it cannot' ($t[-1] -match '^done: 1 good|^failed: .*Defender could not')

Check 'still running' (-not $w.HasExited)
Stop-Process $w -Force -ErrorAction SilentlyContinue
& $Exe list
(Log) -split "`n" | Where-Object { $_ -notmatch '^  ' }
Get-Content "$log.err"
if ($fail) { "$fail failed"; exit 1 }
'Engine good'
exit 0
