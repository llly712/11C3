#define AppName "LumaWindows"
#define AppVersion "0.1.3"

[Setup]
AppId={{E7F50B72-6A50-48D2-92D8-10037AF5649F}
AppName={#AppName}
AppVersion={#AppVersion}
DefaultDirName={localappdata}\Programs\LumaWindows
DefaultGroupName=LumaWindows
DisableProgramGroupPage=yes
UninstallDisplayIcon={app}\LumaWindows.exe
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.17763
OutputDir=dist
OutputBaseFilename=LumaWindows-Setup-x64
Compression=lzma2/fast
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
SetupIconFile=lumawindows\assets\luma.ico

[Files]
Source: "dist\LumaWindows\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{userprograms}\LumaWindows"; Filename: "{app}\LumaWindows.exe"

[Run]
Filename: "{app}\LumaWindows.exe"; Description: "Start LumaWindows"; Flags: nowait postinstall skipifsilent
