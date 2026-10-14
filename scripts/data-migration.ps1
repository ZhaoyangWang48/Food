param(
    [Parameter(Mandatory=$true)][ValidateSet('inspect','backup','verify','restore')][string]$Mode,
    [string]$Python='',
    [string]$Container='yanxu-mysql-1',
    [string]$Endpoint='http://127.0.0.1:8333',
    [string]$Bucket='yanxu-private-photos',
    [string]$Credentials='',
    [string]$BackendJar='',
    [string]$Databases='',
    [string]$Output='',
    [string]$Package='',
    [string]$Prefix='',
    [switch]$GrantAppUser,
    [switch]$WritersStopped
)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
if (-not $Python) {
    $command=Get-Command python -ErrorAction SilentlyContinue
    if ($command) { $Python=$command.Source }
    elseif (Test-Path -LiteralPath 'X:\Python\python.exe') { $Python='X:\Python\python.exe' }
    else { throw 'Python 3.11+ is required; pass -Python with its executable path.' }
}
$arguments=@((Join-Path $PSScriptRoot 'data-migration.py'),$Mode,'--container',$Container,'--endpoint',$Endpoint,'--bucket',$Bucket)
foreach ($pair in @(@('--credentials',$Credentials),@('--backend-jar',$BackendJar),@('--databases',$Databases),@('--output',$Output),@('--package',$Package),@('--prefix',$Prefix))) {
    if ($pair[1]) { $arguments+=$pair }
}
if ($GrantAppUser) { $arguments+='--grant-app-user' }
if ($WritersStopped) { $arguments+='--writers-stopped' }
& $Python @arguments
if ($LASTEXITCODE -ne 0) { throw "Migration tool failed with exit code $LASTEXITCODE; inspect partial output before retrying." }
