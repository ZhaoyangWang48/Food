$ErrorActionPreference = 'Stop'
$testUrl = $env:SPRING_DATASOURCE_URL
if ($testUrl -notmatch '^jdbc:mysql://[^/?#]+/[A-Za-z0-9_]+_test_[A-Za-z0-9_]+(?:\?[^#]*)?$') {
    throw '请先将 SPRING_DATASOURCE_URL 指向专门的 MySQL 测试库（库名须包含 _test_）。'
}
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
