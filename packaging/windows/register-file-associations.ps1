# 页见 PageLens 文件关联注册脚本（安装后默认打开方式）。
# 用法（以当前用户运行即可，无需管理员）：
#   powershell -ExecutionPolicy Bypass -File register-file-associations.ps1 -ExePath "C:\Program Files\PageLens\PageLens.exe"
# 作用：把 .pdf 等兼容格式的默认打开方式注册为 PageLens，并写入「默认应用」候选列表。
param(
    [Parameter(Mandatory = $true)][string]$ExePath,
    [string[]]$Extensions = @('.pdf'),
    [string]$ProgId = 'PageLens.PdfDocument'
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $ExePath)) { throw "找不到可执行文件：$ExePath" }
$ExePath = (Resolve-Path -LiteralPath $ExePath).Path
$AppName = '页见 PageLens'

function Set-RegistryValue([string]$Key, [string]$Name, [string]$Value, [string]$Type = 'String') {
    if (-not (Test-Path $Key)) { New-Item -Path $Key -Force | Out-Null }
    New-ItemProperty -Path $Key -Name $Name -Value $Value -PropertyType $Type -Force | Out-Null
}

# 1. ProgID：说明文件类型以及打开命令
$classes = 'HKCU:\Software\Classes'
Set-RegistryValue "$classes\$ProgId" '(default)' 'PageLens PDF 文档'
Set-RegistryValue "$classes\$ProgId" 'FriendlyTypeName' 'PDF 文档'
Set-RegistryValue "$classes\$ProgId\DefaultIcon" '(default)' "`"$ExePath`",0"
Set-RegistryValue "$classes\$ProgId\shell\open\command" '(default)' "`"$ExePath`" `"%1`""
Set-RegistryValue "$classes\$ProgId\Application" 'ApplicationName' $AppName

# 2. 逐格式写入默认打开方式，并加入 OpenWithProgids（右键「打开方式」可见）
foreach ($ext in $Extensions) {
    $extKey = "$classes\$ext"
    Set-RegistryValue $extKey '(default)' $ProgId
    Set-RegistryValue "$extKey\OpenWithProgids" $ProgId '' 'ExpandString'
}

# 3. 在「默认应用」里登记本应用及其支持的格式
$appKey = 'HKCU:\Software\PageLens\Capabilities'
Set-RegistryValue $appKey 'ApplicationName' $AppName
Set-RegistryValue $appKey 'ApplicationDescription' '页见 PageLens 离线 PDF 阅读与编辑'
$faKey = "$appKey\FileAssociations"
foreach ($ext in $Extensions) { Set-RegistryValue $faKey $ext $ProgId }
Set-RegistryValue 'HKCU:\Software\RegisteredApplications' 'PageLens' 'Software\PageLens\Capabilities'

# 4. 通知外壳刷新关联缓存
try {
    if (-not ('PageLensShellNotify' -as [type])) {
        Add-Type -Namespace '' -Name 'PageLensShellNotify' -MemberDefinition @'
[System.Runtime.InteropServices.DllImport("shell32.dll", CharSet = System.Runtime.InteropServices.CharSet.Auto)]
public static extern void SHChangeNotify(int wEventId, int uFlags, System.IntPtr dwItem1, System.IntPtr dwItem2);
'@
    }
    [PageLensShellNotify]::SHChangeNotify(0x08000000, 0x0000, [System.IntPtr]::Zero, [System.IntPtr]::Zero)
} catch { }

Write-Host "已为 $($Extensions -join ', ') 注册默认打开方式：$ExePath"
