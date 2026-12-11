; AVBox Windows 安装包（Inno Setup 6）
;
; 为什么不用 jpackage 的 MSI：
;   jpackage 生成的 MSI 没有向导界面（模板里不引 WixUI），--win-dir-chooser 对 MSI 无效，
;   安装位置被写死为 per-user 的 %LOCALAPPDATA%\AVBox，用户无法改盘。
;   这里直接用 Inno Setup 打包 jpackage 产出的 app-image（createDistributable 产物），
;   安装向导里可以自由选目录、选为所有用户/仅当前用户安装。
;
; 构建：见 desktop/build.gradle.kts 的 packageExe 任务（iscc /DAppVersion=... 传入版本）。

#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif
#ifndef SourceDir
  #define SourceDir "..\build\compose\binaries\main\app\AVBox"
#endif
#ifndef OutDir
  #define OutDir "..\build\compose\binaries\main\exe"
#endif

#define AppName "AVBox"
#define AppExe "AVBox.exe"
#define AppPublisher "AVBox"
; 指向桌面端界面（与手机端同一仓库）
#define AppUrl "https://github.com/lwang1997/AVBox"

[Setup]
; AppId 在 Inno 体系内唯一标识本产品，跨版本必须保持不变，否则新版本是并存安装而不是升级。
AppId={{B7A1C3D5-2E4F-4A6B-9C8D-0E1F2A3B4C5D}
AppName={#AppName}
AppVersion={#AppVersion}
AppVerName={#AppName} {#AppVersion}
AppPublisher={#AppPublisher}
AppPublisherURL={#AppUrl}
AppSupportURL={#AppUrl}/issues
AppUpdatesURL={#AppUrl}/releases
VersionInfoVersion={#AppVersion}
VersionInfoCompany={#AppPublisher}
VersionInfoDescription={#AppName} Setup
VersionInfoProductName={#AppName}

; 默认装到 D 盘（用户偏好，见 Code 段 GetDefaultDir），也可以在向导里改回 C 盘或别处。
DefaultDirName={code:GetDefaultDir}
DisableDirPage=no
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes

; 允许普通用户安装（装到 %LOCALAPPDATA%\Programs），
; 但向导里会多一个「为所有用户安装」的选择，选了才要管理员权限。
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog

ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0

OutputDir={#OutDir}
OutputBaseFilename={#AppName}_{#AppVersion}_windows-x64_setup
SetupIconFile=..\icons\app.ico
UninstallDisplayIcon={app}\{#AppExe}
UninstallDisplayName={#AppName}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern

; 升级时若旧版本还在运行，让 Restart Manager 提示关闭，避免文件占用导致安装失败。
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "zh"; MessagesFile: "ChineseSimplified.isl"

[Messages]
; 明确告诉用户这里可以换盘
SelectDirDesc={#AppName} 会安装到下面的文件夹。不想装在 C 盘的话，点「浏览」选别的盘（例如 D:\AVBox）。
WelcomeLabel2=这将安装 [name/ver] 到你的电脑。%n%n如果不想装在 C 盘，下一步可以自己选安装位置。

[Tasks]
Name: "desktopicon"; Description: "创建桌面快捷方式"; GroupDescription: "附加任务："; Flags: unchecked

[Files]
; app-image 整目录：AVBox.exe + app/（jar 与资源）+ runtime/（裁剪 JRE）+ libmpv-2.dll
Source: "{#SourceDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{#AppName}"; Filename: "{app}\{#AppExe}"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExe}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#AppExe}"; Description: "启动 {#AppName}"; Flags: nowait postinstall skipifsilent

[Code]
{ 默认目录：有可写的固定 D 盘就装 D:\AVBox，否则退回系统默认（用户目录/Program Files）。 }
function GetDefaultDir(Param: String): String;
var
  FreeMB, TotalMB: Cardinal;
begin
  if GetSpaceOnDisk('D:\', True, FreeMB, TotalMB) then
    Result := 'D:\AVBox'
  else
    Result := ExpandConstant('{autopf}\AVBox');
end;
