param(
    [string]$Studio = 'X:\Android_Studio\bin\studio64.exe',
    [string]$Sdk = 'X:\AndroidSdk',
    [string]$Avd = 'X:\AndroidAvd'
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path -LiteralPath $Studio)) {
    throw "Android Studio not found at $Studio"
}
if (-not (Test-Path -LiteralPath $Sdk)) {
    throw "Android SDK not found at $Sdk"
}
if (Get-Process studio64 -ErrorAction SilentlyContinue) {
    Write-Warning "Android Studio is already running. Open $(Join-Path $projectRoot 'android') in its existing window, or close Studio normally before using this script."
    return
}

$env:ANDROID_HOME = $Sdk
$env:ANDROID_AVD_HOME = $Avd
$env:GRADLE_USER_HOME = Join-Path $projectRoot '.local/gradle'
if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath 'X:\Java JDK 21')) {
    $env:JAVA_HOME = 'X:\Java JDK 21'
}

& $Studio (Join-Path $projectRoot 'android')
