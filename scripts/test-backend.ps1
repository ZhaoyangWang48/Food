$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$passwordFile = Join-Path $projectRoot '.local/mysql-app-password.txt'
if (-not (Test-Path -LiteralPath $passwordFile)) { throw '缺少本地 MySQL 密码文件，请先运行 .\scripts\init-local.ps1' }
$previousPassword = $env:YANXU_DB_PASSWORD
try {
    $env:YANXU_DB_PASSWORD = [System.IO.File]::ReadAllText($passwordFile).Trim()
    Push-Location (Join-Path $projectRoot 'backend')
    try { & '.\mvnw.cmd' -B -ntp "-Dmaven.repo.local=$projectRoot\.local\m2" test; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE } }
    finally { Pop-Location }
}
finally { $env:YANXU_DB_PASSWORD = $previousPassword }
