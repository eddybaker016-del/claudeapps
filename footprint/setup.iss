; Makes FootprintSetup.exe
[Setup]
AppId={{6E0C2B0B-7C59-4F0B-9B7B-0F6D2E6C1A55}
AppName=Footprint
AppVersion={#Version}
AppPublisher=Eddy
DefaultDirName={autopf}\Footprint
DisableProgramGroupPage=yes
DisableDirPage=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.17763
OutputDir=.
OutputBaseFilename=FootprintSetup
SetupIconFile=App\footprint.ico
UninstallDisplayIcon={app}\Footprint.exe
WizardStyle=modern
Compression=lzma2
SolidCompression=yes
CloseApplications=force

[Files]
Source: "out\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs

; Pages of an older version that no longer exist.
[InstallDelete]
Type: filesandordirs; Name: "{app}\ui"

[Icons]
Name: "{autoprograms}\Footprint"; Filename: "{app}\Footprint.exe"
Name: "{autodesktop}\Footprint"; Filename: "{app}\Footprint.exe"

[Run]
; Once a day it looks at what is due (cleaning, updates) and stops again. This also replaces the task of older versions, which kept running.
Filename: "{app}\Footprint.exe"; Parameters: "--register"; Flags: runhidden
Filename: "{app}\Footprint.exe"; Description: "Open Footprint"; Flags: nowait postinstall skipifsilent runascurrentuser

[Code]
// A copy that is still running holds its files. The versions that recorded installs also left Windows recording for them.
function PrepareToInstall(var NeedsRestart: Boolean): String;
var Code: Integer;
begin
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/IM Footprint.exe /F', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Exec(ExpandConstant('{sys}\logman.exe'), 'stop Footprint-Files -ets', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Exec(ExpandConstant('{sys}\logman.exe'), 'stop Footprint-Network -ets', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Result := '';
end;

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/IM Footprint.exe /F"; Flags: runhidden; RunOnceId: "Stop"
Filename: "{sys}\schtasks.exe"; Parameters: "/Delete /TN Footprint /F"; Flags: runhidden; RunOnceId: "Task"
