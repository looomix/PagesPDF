param(
    [string]$Gradle = 'gradle',
    [string]$Iscc = '',
    [string]$InitScript = ''
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path

if (-not $Iscc) {
    $candidates = @(
        'C:\Program Files (x86)\Inno Setup 6\ISCC.exe',
        'C:\Program Files\Inno Setup 6\ISCC.exe'
    )
    $Iscc = $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $Iscc) {
        throw '未找到 ISCC.exe，请安装 Inno Setup 6，或通过 -Iscc 指定 ISCC.exe 路径。'
    }
}
if (-not (Test-Path -LiteralPath $Iscc)) { throw "找不到 ISCC：$Iscc" }

if (-not $env:PAGELENS_NATIVE_LIB -or -not (Test-Path -LiteralPath $env:PAGELENS_NATIVE_LIB)) {
    $guess = Join-Path $repo 'target\release\pagelens_ffi.dll'
    if (Test-Path -LiteralPath $guess) {
        $env:PAGELENS_NATIVE_LIB = $guess
    } else {
        throw '请先运行 cargo build -p pagelens-ffi --release，并设置环境变量 PAGELENS_NATIVE_LIB。'
    }
}
if (-not $env:PAGELENS_OCR_MODELS) {
    $models = Join-Path $repo 'crates\pagelens-ocr\models'
    if (Test-Path -LiteralPath $models) { $env:PAGELENS_OCR_MODELS = $models }
}

$distDir = Join-Path $repo 'apps\composeApp\build\compose\binaries\main\app\PagesPDF'
Write-Host '正在生成可运行目录（:composeApp:createDistributable）…'
# 清理旧的可运行目录与临时目录，确保最新的原生库资源真正进入安装包。
if (Test-Path -LiteralPath $distDir) { Remove-Item -LiteralPath $distDir -Recurse -Force }
$tmpDist = Join-Path $repo 'apps\composeApp\build\compose\tmp\createDistributable'
if (Test-Path -LiteralPath $tmpDist) { Remove-Item -LiteralPath $tmpDist -Recurse -Force }
$gradleArgs = @()
if ($InitScript) { $gradleArgs += @('--init-script', $InitScript) }
$gradleArgs += @('-p', (Join-Path $repo 'apps'), ':composeApp:createDistributable', '--console=plain')
& $Gradle @gradleArgs
if ($LASTEXITCODE -ne 0) { throw "Gradle 构建失败（exit $LASTEXITCODE）" }
if (-not (Test-Path -LiteralPath (Join-Path $distDir 'PagesPDF.exe'))) {
    throw "缺少可运行目录：$distDir"
}
if (-not (Test-Path -LiteralPath (Join-Path $distDir 'app\resources\native\pagelens_ffi.dll'))) {
    throw '桌面包缺少打包后的原生库，请确认 PAGELENS_NATIVE_LIB 指向 pagelens_ffi.dll。'
}

Write-Host '正在编译 Inno Setup 中文安装包…'
& $Iscc (Join-Path $PSScriptRoot 'PageLens.iss')
if ($LASTEXITCODE -ne 0) { throw "ISCC 编译失败（exit $LASTEXITCODE）" }

$out = Join-Path $repo 'dist-installer\PagesPDF-Setup-0.0.1-x64.exe'
if (-not (Test-Path -LiteralPath $out)) { throw "未找到安装包输出：$out" }
$hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $out).Hash
Write-Host "已生成：$out"
Write-Host "SHA256：$hash"
