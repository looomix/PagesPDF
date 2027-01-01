; PagesPDF Windows 安装包（Inno Setup 中文 EXE，按当前用户安装，无需管理员权限）
; 编译：ISCC.exe packaging\windows\PageLens.iss（内部文件名沿用，产品名已更名为 PagesPDF）
; 产物：dist-installer\PagesPDF-Setup-0.0.1-x64.exe

#define MyAppName "PagesPDF"
#define MyAppVersion "0.0.1"
#define MyAppPublisher "looomix"
#define MyAppExeName "PagesPDF.exe"

[Setup]
AppId={{8D3E3A74-4E5B-4A3B-9F2C-7C1E5B2B7A11}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppVerName={#MyAppName} {#MyAppVersion}
AppPublisher={#MyAppPublisher}
VersionInfoVersion=0.0.1.0
VersionInfoProductVersion=0.0.1
DefaultDirName={autopf}\PagesPDF
DisableDirPage=no
UsePreviousAppDir=yes
DefaultGroupName=PagesPDF
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=..\..\dist-installer
OutputBaseFilename=PagesPDF-Setup-{#MyAppVersion}-x64
SetupIconFile=PageLens.ico
UninstallDisplayIcon={app}\{#MyAppExeName}
UninstallDisplayName={#MyAppName}
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
CloseApplications=yes
RestartApplications=no
AllowNoIcons=yes
ShowLanguageDialog=no
SetupLogging=yes

[Languages]
Name: "zh"; MessagesFile: "ChineseSimplified.isl"

[Tasks]
Name: "associate"; Description: "将 PagesPDF 加入 .pdf 的「打开方式」列表"; GroupDescription: "关联与快捷方式："
Name: "desktopicon"; Description: "创建桌面快捷方式"; GroupDescription: "附加任务："; Flags: unchecked

[Files]
Source: "..\..\apps\composeApp\build\compose\binaries\main\app\PagesPDF\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "register-file-associations.ps1"; DestDir: "{app}\packaging"; Flags: ignoreversion
Source: "unregister-file-associations.ps1"; DestDir: "{app}\packaging"; Flags: ignoreversion

[Icons]
Name: "{userprograms}\PagesPDF"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; IconFilename: "{app}\{#MyAppExeName}"
Name: "{userprograms}\卸载 PagesPDF"; Filename: "{uninstallexe}"
Name: "{userdesktop}\PagesPDF"; Filename: "{app}\{#MyAppExeName}"; WorkingDir: "{app}"; Tasks: desktopicon

[Registry]
; ProgID 与「打开方式」候选项（始终注册，方便右键用 PagesPDF 打开；内部 ProgID 键名沿用 PageLens.PdfDocument 以兼容旧版升级与卸载清理）
Root: HKCU; Subkey: "Software\Classes\PageLens.PdfDocument"; ValueType: string; ValueName: ""; ValueData: "PagesPDF PDF 文档"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\PageLens.PdfDocument"; ValueType: string; ValueName: "FriendlyTypeName"; ValueData: "PDF 文档"
Root: HKCU; Subkey: "Software\Classes\PageLens.PdfDocument\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: "{app}\{#MyAppExeName},0"
Root: HKCU; Subkey: "Software\Classes\PageLens.PdfDocument\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#MyAppExeName}"" ""%1"""
Root: HKCU; Subkey: "Software\Classes\PageLens.PdfDocument\Application"; ValueType: string; ValueName: "ApplicationName"; ValueData: "PagesPDF"
Root: HKCU; Subkey: "Software\Classes\.pdf\OpenWithProgids"; ValueType: string; ValueName: "PageLens.PdfDocument"; ValueData: ""; Flags: uninsdeletevalue
Root: HKCU; Subkey: "Software\PageLens\Capabilities"; ValueType: string; ValueName: "ApplicationName"; ValueData: "PagesPDF"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\PageLens\Capabilities"; ValueType: string; ValueName: "ApplicationDescription"; ValueData: "PagesPDF 离线 PDF 工作台"
Root: HKCU; Subkey: "Software\PageLens\Capabilities\FileAssociations"; ValueType: string; ValueName: ".pdf"; ValueData: "PageLens.PdfDocument"
Root: HKCU; Subkey: "Software\RegisteredApplications"; ValueType: string; ValueName: "PageLens"; ValueData: "Software\PageLens\Capabilities"; Flags: uninsdeletevalue
; 资源管理器右键菜单固定项「用 PagesPDF 打开」（始终注册，不依赖可选任务）
Root: HKCU; Subkey: "Software\Classes\SystemFileAssociations\.pdf\shell\PagesPDFOpen"; ValueType: string; ValueName: ""; ValueData: "用 PagesPDF 打开"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\SystemFileAssociations\.pdf\shell\PagesPDFOpen"; ValueType: string; ValueName: "Icon"; ValueData: "{app}\{#MyAppExeName},0"
Root: HKCU; Subkey: "Software\Classes\SystemFileAssociations\.pdf\shell\PagesPDFOpen\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#MyAppExeName}"" ""%1"""; Flags: uninsdeletekey

[Run]
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\packaging\register-file-associations.ps1"" -ExePath ""{app}\{#MyAppExeName}"""; Tasks: associate; Flags: runhidden waituntilterminated
Filename: "{app}\{#MyAppExeName}"; Description: "启动 PagesPDF"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\packaging\unregister-file-associations.ps1"""; Flags: runhidden waituntilterminated; RunOnceId: "UnregisterPageLensAssociations"
