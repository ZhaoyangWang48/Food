$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
foreach ($path in @('.local/mysql-app-password.txt', '.local/s3-access-key.txt', '.local/s3-secret-key.txt')) {
    if (-not (Test-Path -LiteralPath (Join-Path $projectRoot $path))) { throw '请先运行 .\scripts\init-local.ps1' }
}
$previousDb = $env:YANXU_DB_PASSWORD
$previousAccess = $env:YANXU_S3_ACCESS_KEY
$previousSecret = $env:YANXU_S3_SECRET_KEY
$previousEnabled = $env:YANXU_STORAGE_ENABLED
try {
    $env:YANXU_DB_PASSWORD = [System.IO.File]::ReadAllText((Join-Path $projectRoot '.local/mysql-app-password.txt')).Trim()
    $env:YANXU_S3_ACCESS_KEY = [System.IO.File]::ReadAllText((Join-Path $projectRoot '.local/s3-access-key.txt')).Trim()
    $env:YANXU_S3_SECRET_KEY = [System.IO.File]::ReadAllText((Join-Path $projectRoot '.local/s3-secret-key.txt')).Trim()
    $env:YANXU_STORAGE_ENABLED = 'true'
    Push-Location (Join-Path $projectRoot 'backend')
    try {
        & '.\mvnw.cmd' -B -ntp "-Dmaven.repo.local=$projectRoot\.local\m2" '-Dtest=PhotoStorageIntegrationTests' test
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    } finally { Pop-Location }
} finally {
    $env:YANXU_DB_PASSWORD = $previousDb
    $env:YANXU_S3_ACCESS_KEY = $previousAccess
    $env:YANXU_S3_SECRET_KEY = $previousSecret
    $env:YANXU_STORAGE_ENABLED = $previousEnabled
}
