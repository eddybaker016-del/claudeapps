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

[Icons]
Name: "{autoprograms}\Footprint"; Filename: "{app}\Footprint.exe"
Name: "{autodesktop}\Footprint"; Filename: "{app}\Footprint.exe"

[Run]
; Starts with Windows, already with administrator rights, so Windows doesn't ask every time.
Filename: "{app}\Footprint.exe"; Parameters: "--register"; Flags: runhidden
; A silent update starts it again in the background, so watching goes on.
Filename: "{sys}\schtasks.exe"; Parameters: "/Run /TN Footprint"; Flags: runhidden skipifnotsilent
Filename: "{app}\Footprint.exe"; Description: "Open Footprint"; Flags: nowait postinstall skipifsilent runascurrentuser

[Code]
// A copy that is still running holds its files, and hides instead of closing when asked nicely.
function PrepareToInstall(var NeedsRestart: Boolean): String;
var Code: Integer;
begin
  Exec(ExpandConstant('{sys}\taskkill.exe'), '/IM Footprint.exe /F', '', SW_HIDE, ewWaitUntilTerminated, Code);
  Result := '';
end;

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/IM Footprint.exe /F"; Flags: runhidden; RunOnceId: "Stop"
Filename: "{sys}\logman.exe"; Parameters: "stop Footprint-Files -ets"; Flags: runhidden; RunOnceId: "Files"
Filename: "{sys}\logman.exe"; Parameters: "stop Footprint-Network -ets"; Flags: runhidden; RunOnceId: "Network"
Filename: "{sys}\schtasks.exe"; Parameters: "/Delete /TN Footprint /F"; Flags: runhidden; RunOnceId: "Task"
