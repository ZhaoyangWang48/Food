$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$secretDirectory = Join-Path $projectRoot '.local'
New-Item -ItemType Directory -Path $secretDirectory -Force | Out-Null

foreach ($name in @('mysql-root-password.txt', 'mysql-app-password.txt')) {
    $path = Join-Path $secretDirectory $name
    if (Test-Path -LiteralPath $path) {
        continue
    }

    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    $password = -join ($bytes | ForEach-Object { $_.ToString('x2') })
    [System.IO.File]::WriteAllText($path, $password)
}

foreach ($name in @('s3-access-key.txt', 's3-secret-key.txt')) {
    $path = Join-Path $secretDirectory $name
    if (Test-Path -LiteralPath $path) { continue }
    $bytes = New-Object byte[] 32
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    [System.IO.File]::WriteAllText($path, (-join ($bytes | ForEach-Object { $_.ToString('x2') })))
}

$s3ConfigPath = Join-Path $secretDirectory 'seaweed-s3.json'
if (-not (Test-Path -LiteralPath $s3ConfigPath)) {
    $accessKey = [System.IO.File]::ReadAllText((Join-Path $secretDirectory 's3-access-key.txt')).Trim()
    $secretKey = [System.IO.File]::ReadAllText((Join-Path $secretDirectory 's3-secret-key.txt')).Trim()
    $configuration = @{
        identities = @(@{
            name = 'yanxu-local'
            credentials = @(@{ accessKey = $accessKey; secretKey = $secretKey })
            actions = @('Admin', 'Read', 'Write', 'List')
        })
    } | ConvertTo-Json -Depth 8
    [System.IO.File]::WriteAllText($s3ConfigPath, $configuration)
}

Write-Output 'Local database and S3 credentials are ready in .local/ (ignored by Git).'
