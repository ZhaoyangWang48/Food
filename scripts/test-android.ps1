param(
    [switch]$Connected,
    [string]$ApiBaseUrl
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$previousGradleHome = $env:GRADLE_USER_HOME
try {
    # Java test workers can fail to read a classpath argfile under a non-ASCII user profile.
    $env:GRADLE_USER_HOME = Join-Path $projectRoot '.local/gradle'
    $tasks = @(':app:assembleDebug', ':app:testDebugUnitTest', ':app:assembleDebugAndroidTest')
    if ($Connected) { $tasks += ':app:connectedDebugAndroidTest' }
    if ($ApiBaseUrl) { $tasks += "-PyanxuApiBaseUrl=$ApiBaseUrl" }
    Push-Location (Join-Path $projectRoot 'android')
    try {
        & '.\gradlew.bat' @tasks
        if ($LASTEXITCODE -ne 0) { throw "Android verification failed with exit code $LASTEXITCODE" }
    }
    finally { Pop-Location }
}
finally {
    $env:GRADLE_USER_HOME = $previousGradleHome
}
