# 页见 PageLens 文件关联清理脚本（卸载时运行），只清理本软件写入的关联键。
# 用法：powershell -ExecutionPolicy Bypass -File unregister-file-associations.ps1
param(
    [string[]]$Extensions = @('.pdf'),
    [string]$ProgId = 'PageLens.PdfDocument'
)

$ErrorActionPreference = 'Continue'
$classes = 'HKCU:\Software\Classes'

foreach ($ext in $Extensions) {
    $extKey = "$classes\$ext"
    if (Test-Path $extKey) {
        $current = (Get-ItemProperty -Path $extKey -Name '(default)' -ErrorAction SilentlyContinue).'(default)'
        if ($current -eq $ProgId) { Remove-ItemProperty -Path $extKey -Name '(default)' -ErrorAction SilentlyContinue }
        Remove-ItemProperty -Path "$extKey\OpenWithProgids" -Name $ProgId -ErrorAction SilentlyContinue
    }
}

if (Test-Path "$classes\$ProgId") { Remove-Item -Path "$classes\$ProgId" -Recurse -Force -ErrorAction SilentlyContinue }
if (Test-Path 'HKCU:\Software\PageLens') { Remove-Item -Path 'HKCU:\Software\PageLens' -Recurse -Force -ErrorAction SilentlyContinue }
Remove-ItemProperty -Path 'HKCU:\Software\RegisteredApplications' -Name 'PageLens' -ErrorAction SilentlyContinue

Write-Host "已清理 PageLens 文件关联：$($Extensions -join ', ')"
