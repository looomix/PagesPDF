# PagesPDF 文件关联清理脚本（卸载时运行），只清理本软件写入的关联键。内部键名沿用旧版以避免升级后残留。
# 用法：powershell -ExecutionPolicy Bypass -File unregister-file-associations.ps1
param(
    [string[]]$Extensions = @('.pdf'),
    [string]$ProgId = 'PageLens.PdfDocument'
)

$ErrorActionPreference = 'Continue'
$classes = 'HKCU:\Software\Classes'

foreach ($ext in $Extensions) {
    $key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey("Software\Classes\$ext", $true)
    if ($key) {
        try {
            if ($key.GetValue('') -eq $ProgId) { $key.DeleteValue('', $false) }
        } finally { $key.Close() }
    }
    $owp = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey("Software\Classes\$ext\OpenWithProgids", $true)
    if ($owp) {
        try {
            if ($owp.GetValueNames() -contains $ProgId) { $owp.DeleteValue($ProgId, $false) }
        } finally { $owp.Close() }
    }
    $verbKey = "$classes\SystemFileAssociations\$ext\shell\PagesPDFOpen"
    if (Test-Path $verbKey) { Remove-Item -Path $verbKey -Recurse -Force -ErrorAction SilentlyContinue }
}

if (Test-Path "$classes\$ProgId") { Remove-Item -Path "$classes\$ProgId" -Recurse -Force -ErrorAction SilentlyContinue }
if (Test-Path 'HKCU:\Software\PageLens') { Remove-Item -Path 'HKCU:\Software\PageLens' -Recurse -Force -ErrorAction SilentlyContinue }
Remove-ItemProperty -Path 'HKCU:\Software\RegisteredApplications' -Name 'PageLens' -ErrorAction SilentlyContinue

Write-Host "已清理 PagesPDF 文件关联：$($Extensions -join ', ')"
