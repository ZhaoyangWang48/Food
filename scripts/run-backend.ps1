param(
    [switch]$Photos = ($env:YANXU_STORAGE_ENABLED -eq 'true'),
    [switch]$EnableAi = ($env:YANXU_AI_PROVIDER -eq 'openai')
)
$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$passwordFile = Join-Path $projectRoot '.local/mysql-app-password.txt'
if (-not (Test-Path -LiteralPath $passwordFile)) {
    throw 'Run scripts/init-local.ps1 first.'
}

if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/javac.exe') -PathType Leaf)) {
    throw 'Set JAVA_HOME to your JDK 21 installation directory.'
}
$settings = @{
    YANXU_DB_PASSWORD = [IO.File]::ReadAllText($passwordFile).Trim()
    YANXU_STORAGE_ENABLED = $Photos.IsPresent.ToString().ToLowerInvariant()
    YANXU_AI_PROVIDER = if ($EnableAi) { 'openai' } else { 'none' }
    PATH = "$env:JAVA_HOME\bin;$env:PATH"
    MAVEN_USER_HOME = Join-Path $projectRoot '.local/maven'
}
if ($Photos) {
    $settings.YANXU_S3_ACCESS_KEY = [IO.File]::ReadAllText((Join-Path $projectRoot '.local/s3-access-key.txt')).Trim()
    $settings.YANXU_S3_SECRET_KEY = [IO.File]::ReadAllText((Join-Path $projectRoot '.local/s3-secret-key.txt')).Trim()
}
if (-not $EnableAi) {
    $settings.YANXU_AI_VISIONENABLED = 'false'
} elseif ([string]::IsNullOrWhiteSpace($env:YANXU_KIMI_API_KEY)) {
    $key = Read-Host 'Enter your own Kimi API key for this session' -AsSecureString
    try {
        if ($key.Length -eq 0) { throw 'A Kimi API key is required with -EnableAi.' }
        $settings.YANXU_KIMI_API_KEY = [Net.NetworkCredential]::new('', $key).Password
    } finally { $key.Dispose() }
}
$previous = @{}
Push-Location (Join-Path $projectRoot 'backend')
try {
    foreach ($name in $settings.Keys) {
        $previous[$name] = [Environment]::GetEnvironmentVariable($name)
        Set-Item -LiteralPath "Env:$name" -Value $settings[$name]
    }
    & '.\mvnw.cmd' "-Dmaven.repo.local=$projectRoot\.local\m2" spring-boot:run
    if ($LASTEXITCODE -ne 0) { throw "Backend exited with code $LASTEXITCODE" }
}
finally {
    Pop-Location
    foreach ($name in $previous.Keys) {
        if ($null -eq $previous[$name]) { Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue }
        else { Set-Item -LiteralPath "Env:$name" -Value $previous[$name] }
    }
}
