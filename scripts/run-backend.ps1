$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$passwordFile = Join-Path $projectRoot '.local/mysql-app-password.txt'
if (-not (Test-Path -LiteralPath $passwordFile)) {
    throw 'Run scripts/init-local.ps1 first.'
}

$env:YANXU_DB_PASSWORD = [System.IO.File]::ReadAllText($passwordFile).Trim()
if ($env:YANXU_STORAGE_ENABLED -eq 'true') {
    $env:YANXU_S3_ACCESS_KEY = [System.IO.File]::ReadAllText((Join-Path $projectRoot '.local/s3-access-key.txt')).Trim()
    $env:YANXU_S3_SECRET_KEY = [System.IO.File]::ReadAllText((Join-Path $projectRoot '.local/s3-secret-key.txt')).Trim()
}
$localJdk = 'X:\Java JDK 21'
if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath $localJdk)) {
    $env:JAVA_HOME = $localJdk
}
if (-not $env:JAVA_HOME) {
    throw 'JDK 21 is required; set JAVA_HOME before running this script.'
}
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:MAVEN_USER_HOME = Join-Path $projectRoot '.local/maven'
$maven = Join-Path $projectRoot 'backend/mvnw.cmd'
Push-Location (Join-Path $projectRoot 'backend')
try {
    & $maven "-Dmaven.repo.local=$projectRoot\.local\m2" spring-boot:run
    if ($LASTEXITCODE -ne 0) { throw "Backend exited with code $LASTEXITCODE" }
}
finally {
    Pop-Location
    Remove-Item Env:\YANXU_DB_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:\YANXU_S3_ACCESS_KEY -ErrorAction SilentlyContinue
    Remove-Item Env:\YANXU_S3_SECRET_KEY -ErrorAction SilentlyContinue
}
