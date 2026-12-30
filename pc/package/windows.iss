; Makes dist\iopad-windows-setup.exe from what gamepad.spec built:  ISCC /DVersion=1.0.0 package\windows.iss
[Setup]
AppId=dev.ely.gamepad.desktop
AppName=I/O Pad
AppVersion={#Version}
AppPublisher=MarthEly514
AppPublisherURL=https://github.com/MarthEly514/io-gamepad
DefaultDirName={autopf}\IO-Pad
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
ChangesEnvironment=yes
UninstallDisplayIcon={app}\IO-Pad.exe
SourceDir=..
OutputDir=dist
OutputBaseFilename=iopad-windows-setup

[Files]
Source: "dist\IO-Pad\*"; DestDir: "{app}"; Flags: recursesubdirs ignoreversion

[Icons]
Name: "{autoprograms}\IO Pad"; Filename: "{app}\IO-Pad.exe"

; Makes the iopad command work in every new terminal.
[Registry]
Root: HKCU; Subkey: "Environment"; ValueType: expandsz; ValueName: "Path"; ValueData: "{olddata};{app}"; Check: NotInPath

[Run]
Filename: "{app}\IO-Pad.exe"; Description: "Open I/O Pad"; Flags: nowait postinstall skipifsilent

[Code]
function NotInPath: Boolean;
var
  Path: String;
begin
  Result := not RegQueryStringValue(HKCU, 'Environment', 'Path', Path)
    or (Pos(';' + ExpandConstant('{app}') + ';', ';' + Path + ';') = 0);
end;

procedure CurUninstallStepChanged(Step: TUninstallStep);
var
  Path: String;
begin
  if (Step = usUninstall) and RegQueryStringValue(HKCU, 'Environment', 'Path', Path) then
    if StringChangeEx(Path, ';' + ExpandConstant('{app}'), '', True) > 0 then
      RegWriteExpandStringValue(HKCU, 'Environment', 'Path', Path);
end;
