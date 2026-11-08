param([Parameter(Mandatory=$true)][string]$SdkRoot,[Parameter(Mandatory=$true)][string]$AvdName,[ValidateRange(5554,5680)][int]$Port=5576,[int]$AdbPort=5042,[string]$AvdHome='', [string]$BackendRecord='', [switch]$KeepDatabase)
$ErrorActionPreference='Stop'
$root=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
& (Join-Path $PSScriptRoot 'lan-device.ps1') -Action stop -SdkRoot $SdkRoot -AvdName $AvdName -Port $Port -AdbPort $AdbPort -AvdHome $AvdHome
$record=if($BackendRecord){$BackendRecord}else{Join-Path $root '.local\dual-kitchen\stage2-backend\server.json'}
if (Test-Path -LiteralPath $record) {
 $saved=Get-Content -Raw -LiteralPath $record | ConvertFrom-Json
 $proc=Get-Process -Id $saved.pid -ErrorAction SilentlyContinue
 if ($proc) {
  $cmd=(Get-CimInstance Win32_Process -Filter "ProcessId=$($proc.Id)").CommandLine
  if ($proc.ProcessName -ne 'java' -or $proc.StartTime.ToUniversalTime() -ne ([datetime]$saved.startTime).ToUniversalTime() -or $cmd -notlike "*$($saved.jar)*" -or $cmd -notlike '*--server.address=0.0.0.0*') { throw 'Recorded process is not the LAN backend; backend and database left untouched.' }
  Stop-Process -Id $proc.Id
 }
}
if ($KeepDatabase) { Write-Output 'Database left running as requested.'; return }
$compose=Join-Path $root '.local\dual-kitchen\backend\compose.yaml'
$container='yanxu-dual-kitchen-mysql-1'
$info=docker inspect $container | ConvertFrom-Json
$mount=@($info[0].Mounts | Where-Object Destination -eq '/var/lib/mysql')
$expected=[IO.Path]::GetFullPath((Join-Path $root '.local\dual-kitchen\backend\mysql-data')).TrimEnd('\')
if ($LASTEXITCODE -ne 0 -or $mount.Count -ne 1 -or $mount[0].Type -ne 'bind' -or ![string]::Equals([IO.Path]::GetFullPath($mount[0].Source).TrimEnd('\'),$expected,[StringComparison]::OrdinalIgnoreCase)) { throw 'Cannot verify database mount; database left running.' }
docker stop $container | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Database stop failed.' }
Write-Output 'Dedicated database stopped; its data and Docker Desktop are retained.'
