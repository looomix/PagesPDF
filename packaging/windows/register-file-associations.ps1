# PagesPDF 文件关联注册脚本（把本软件登记为 .pdf 打开方式候选）。
# 用法（以当前用户运行即可，无需管理员）：
#   powershell -ExecutionPolicy Bypass -File register-file-associations.ps1 -ExePath "C:\Program Files\PagesPDF\PagesPDF.exe"
# 作用：注册 ProgID、写入「默认应用」候选列表与右键「打开方式」。Windows 10/11 的最终默认应用仍由用户在系统设置/打开方式中确认。
# 内部 ProgID 键名沿用 PageLens.PdfDocument，以兼容旧版安装的覆盖升级与卸载清理。
param(
    [Parameter(Mandatory = $true)][string]$ExePath,
    [string[]]$Extensions = @('.pdf'),
    [string]$ProgId = 'PageLens.PdfDocument'
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath $ExePath)) { throw "找不到可执行文件：$ExePath" }
$ExePath = (Resolve-Path -LiteralPath $ExePath).Path
$AppName = 'PagesPDF'

function Set-RegistryValue([string]$Key, [string]$Name, [string]$Value, [string]$Type = 'String') {
    if (-not (Test-Path $Key)) { New-Item -Path $Key -Force | Out-Null }
    New-ItemProperty -Path $Key -Name $Name -Value $Value -PropertyType $Type -Force | Out-Null
}

# 1. ProgID：说明文件类型以及打开命令
$classes = 'HKCU:\Software\Classes'
Set-RegistryValue "$classes\$ProgId" '(default)' 'PagesPDF PDF 文档'
Set-RegistryValue "$classes\$ProgId" 'FriendlyTypeName' 'PDF 文档'
Set-RegistryValue "$classes\$ProgId\DefaultIcon" '(default)' "`"$ExePath`",0"
Set-RegistryValue "$classes\$ProgId\shell\open\command" '(default)' "`"$ExePath`" `"%1`""
Set-RegistryValue "$classes\$ProgId\Application" 'ApplicationName' $AppName

# 2. 逐格式写入默认打开方式，并加入 OpenWithProgids（右键「打开方式」可见）
foreach ($ext in $Extensions) {
    $extKey = "$classes\$ext"
    Set-RegistryValue $extKey '(default)' $ProgId
    Set-RegistryValue "$extKey\OpenWithProgids" $ProgId '' 'ExpandString'
    # 2b. 资源管理器右键菜单固定项「用 PagesPDF 打开」（仅扩展名关联，无需改系统默认程序）
    $verbKey = "$classes\SystemFileAssociations\$ext\shell\PagesPDFOpen"
    Set-RegistryValue $verbKey '(default)' '用 PagesPDF 打开'
    Set-RegistryValue $verbKey 'Icon' "`"$ExePath`",0"
    Set-RegistryValue "$verbKey\command" '(default)' "`"$ExePath`" `"%1`""
}

# 3. 在「默认应用」里登记本应用及其支持的格式
$appKey = 'HKCU:\Software\PageLens\Capabilities'
Set-RegistryValue $appKey 'ApplicationName' $AppName
Set-RegistryValue $appKey 'ApplicationDescription' 'PagesPDF 离线 PDF 工作台'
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

Write-Host "已为 $($Extensions -join ', ') 注册打开方式候选：$ExePath"
