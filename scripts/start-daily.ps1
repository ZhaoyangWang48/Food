param([switch]$Build, [switch]$EnableAi)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$launcher = Join-Path $projectRoot '.local/start-api.ps1'

# The USB acceptance session allows one text and one meal photo attempt per workspace/day.
$limits = @{ YANXU_AI_DAILYCALLLIMIT = '1'; YANXU_AI_PHOTODAILYLIMIT = '1'; YANXU_AI_PURCHASEPHOTODAILYLIMIT = '0' }
$previous = @{}
try {
    if ($EnableAi) {
        foreach ($name in $limits.Keys) {
            $previous[$name] = [Environment]::GetEnvironmentVariable($name)
            Set-Item -LiteralPath "Env:$name" -Value $limits[$name]
        }
    }
    if (Test-Path -LiteralPath $launcher -PathType Leaf) {
        & $launcher -Build:$Build -EnableAi:$EnableAi -EnableVision:$EnableAi
    } else {
        & (Join-Path $PSScriptRoot 'init-local.ps1')
        & docker compose -f (Join-Path $projectRoot 'compose.yaml') --profile photos up -d --wait
        if ($LASTEXITCODE -ne 0) { throw 'Could not start Docker Compose services. Check that Docker Desktop is running.' }
        & (Join-Path $PSScriptRoot 'run-backend.ps1') -Photos -EnableAi:$EnableAi
    }
} finally {
    foreach ($name in $previous.Keys) {
        if ($null -eq $previous[$name]) { Remove-Item -LiteralPath "Env:$name" -ErrorAction SilentlyContinue }
        else { Set-Item -LiteralPath "Env:$name" -Value $previous[$name] }
    }
}
