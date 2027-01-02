param(
    [string]$Gradle = 'C:\Users\wuyue\pagelens-dev\gradle\gradle-8.13\bin\gradle.bat',
    [string]$InitScript = ''
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath 'C:\Users\wuyue\pagelens-dev\jdk\jdk-21.0.13.1+2')) {
    $env:JAVA_HOME = 'C:\Users\wuyue\pagelens-dev\jdk\jdk-21.0.13.1+2'
}
if (-not $env:PAGELENS_NATIVE_LIB -or -not (Test-Path -LiteralPath $env:PAGELENS_NATIVE_LIB)) {
    $guess = Join-Path $repo 'target\release\pagelens_ffi.dll'
    if (Test-Path -LiteralPath $guess) { $env:PAGELENS_NATIVE_LIB = $guess }
}
if (-not $env:PAGELENS_OCR_MODELS) {
    $models = Join-Path $repo 'crates\pagelens-ocr\models'
    if (Test-Path -LiteralPath $models) { $env:PAGELENS_OCR_MODELS = $models }
}
$env:PAGELENS_RUN_LARGE_TESTS = '1'
$gradleArgs = @()
if ($InitScript) { $gradleArgs += @('--init-script', $InitScript) }
$gradleArgs += @('-p', (Join-Path $repo 'apps'), ':composeApp:desktopTest', '--tests', 'com.loomix.yejian.ui.LargeDocumentRegressionTest', '--console=plain')
Write-Host '正在运行大文档回归测试（302 页）…'
& $Gradle @gradleArgs
if ($LASTEXITCODE -ne 0) { throw "大文档回归测试失败（exit $LASTEXITCODE）" }
Write-Host '大文档回归测试通过。'
