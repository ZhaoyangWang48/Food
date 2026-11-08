param(
 [Parameter(Mandatory=$true)][string]$SdkRoot,
 [Parameter(Mandatory=$true)][string]$AvdName,
 [ValidateRange(5554,5680)][int]$Port=5576,
 [int]$AdbPort=5042, [string]$AvdHome='', [string]$Apk='',
 [int]$BackendPort=8087, [string]$BackendRecord='',
 [string]$ExpectedBackendSha256='B37F344FAAEB9A28D066FAB884E652BD5CEAAEB716CFAB21FE79E300E375EFD2'
)
$ErrorActionPreference='Stop'
$root=[IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\..'))
$db=Join-Path $root '.local\dual-kitchen\backend'
$runtime=Join-Path $root '.local\dual-kitchen\stage2-backend'
$jar=Join-Path $runtime 'yanxu-api.jar'
$record=if ($BackendRecord) { $BackendRecord } else { Join-Path $runtime 'server.json' }
$java=Join-Path $root '.local\gradle\jdks\eclipse_adoptium-21-amd64-windows.2\bin\java.exe'
$compose=Join-Path $db 'compose.yaml'; $pw=Join-Path $db 'app-password.txt'
foreach($f in @($jar,$java,$compose,$pw,(Join-Path $db 'root-password.txt'))) { if (!(Test-Path -LiteralPath $f)) { throw "Required A-side file missing: $f" } }
if ((Get-FileHash -Algorithm SHA256 -LiteralPath $jar).Hash -ne $ExpectedBackendSha256) { throw 'Backend JAR hash does not match the configured version; refusing to start.' }
docker info --format '{{.ServerVersion}}' | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop first; existing data is untouched.' }
$container='yanxu-dual-kitchen-mysql-1'
$known=@(docker ps -a --filter "name=^/$container`$" --format '{{.Names}}')
if ($known -notcontains $container) { throw 'Dedicated database container is missing; restore its established environment before proceeding.' }
$info=docker inspect $container | ConvertFrom-Json
$mount=@($info[0].Mounts | Where-Object Destination -eq '/var/lib/mysql')
$expected=[IO.Path]::GetFullPath((Join-Path $db 'mysql-data')).TrimEnd('\')
if ($mount.Count -ne 1 -or $mount[0].Type -ne 'bind' -or ![string]::Equals([IO.Path]::GetFullPath($mount[0].Source).TrimEnd('\'),$expected,[StringComparison]::OrdinalIgnoreCase)) { throw 'Unexpected database mount; refusing changes.' }
$listener=Get-NetTCPConnection -State Listen -LocalPort $BackendPort -ErrorAction SilentlyContinue
if ($listener) {
 if (!(Test-Path -LiteralPath $record)) { throw "Port $BackendPort is occupied by an unrecorded service." }
 $saved=Get-Content -Raw -LiteralPath $record | ConvertFrom-Json
 $proc=Get-Process -Id $saved.pid -ErrorAction SilentlyContinue
 $cmd=if($proc){(Get-CimInstance Win32_Process -Filter "ProcessId=$($proc.Id)").CommandLine}else{''}
 if ($saved.sha256 -ne $ExpectedBackendSha256 -or !$proc -or $listener[0].OwningProcess -ne $proc.Id -or $proc.StartTime.ToUniversalTime() -ne ([datetime]$saved.startTime).ToUniversalTime() -or $cmd -notlike "*$jar*" -or $cmd -notlike '*--server.address=0.0.0.0*') { throw "Port $BackendPort is not the recorded LAN backend. Stop that specific service before retrying." }
 Write-Output 'Reusing verified LAN backend.'
} else {
 $dbListener=Get-NetTCPConnection -State Listen -LocalPort 3515 -ErrorAction SilentlyContinue
 if ($dbListener -and $info[0].State.Running -ne $true) { throw 'Port 3515 is occupied by another process.' }
 $binding=@($info[0].HostConfig.PortBindings.'3306/tcp')
 if ($binding.Count -ne 1 -or $binding[0].HostIp -ne '127.0.0.1' -or $binding[0].HostPort -ne '3515') { throw 'Database port binding is unexpected; refusing changes.' }
 if (!$info[0].State.Running) { docker start $container | Out-Null; if ($LASTEXITCODE -ne 0) { throw 'Dedicated database could not be started.' } }
 $dbReady=$false
 for($i=0;$i -lt 120;$i++) { $health=(docker inspect --format '{{.State.Health.Status}}' $container); if ($health -eq 'healthy') { $dbReady=$true; break }; Start-Sleep -Seconds 1 }
 if (!$dbReady) { throw 'Dedicated database did not become healthy.' }
 $names=@('SPRING_DATASOURCE_URL','SPRING_DATASOURCE_USERNAME','SPRING_DATASOURCE_PASSWORD','YANXU_DB_PASSWORD','YANXU_AI_PROVIDER','YANXU_STORAGE_ENABLED','TEMP','TMP','JAVA_TOOL_OPTIONS')
 $old=@{}; foreach($n in $names){$old[$n]=[Environment]::GetEnvironmentVariable($n,'Process')}
 try {
  $env:SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:3515/yanxu_dual_stage2_demo_20261106?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai'
  $env:SPRING_DATASOURCE_USERNAME='yanxu_dual'; $env:SPRING_DATASOURCE_PASSWORD=[IO.File]::ReadAllText($pw).Trim(); $env:YANXU_DB_PASSWORD=$env:SPRING_DATASOURCE_PASSWORD
  $env:YANXU_AI_PROVIDER='none'; $env:YANXU_STORAGE_ENABLED='false'
  $env:TEMP=Join-Path $runtime 'tmp'; $env:TMP=$env:TEMP; $env:JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$env:TEMP"
  New-Item -ItemType Directory -Force $env:TEMP | Out-Null
  $stamp=Get-Date -Format 'yyyyMMdd-HHmmss'
  $proc=Start-Process -FilePath $java -ArgumentList @('-Xmx1200m','-jar',('"'+$jar+'"'),"--server.port=$BackendPort",'--server.address=0.0.0.0','--management.health.redis.enabled=false','--yanxu.market.refresh.enabled=false') -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $runtime "lan-$stamp.log") -RedirectStandardError (Join-Path $runtime "lan-$stamp.err.log")
  @{pid=$proc.Id;startTime=$proc.StartTime.ToUniversalTime().ToString('o');jar=$jar;port=$BackendPort;database='yanxu_dual_stage2_demo_20261106';sha256=(Get-FileHash -Algorithm SHA256 -LiteralPath $jar).Hash} | ConvertTo-Json | Set-Content -LiteralPath $record -Encoding utf8
  $ok=$false; for($i=0;$i -lt 90;$i++){if($proc.HasExited){throw 'Backend exited; inspect LAN logs.'};try{if((Invoke-RestMethod "http://127.0.0.1:$BackendPort/actuator/health" -TimeoutSec 2).status -eq 'UP'){$ok=$true;break}}catch{};Start-Sleep -Seconds 2}; if(!$ok){throw 'Backend did not become healthy; inspect LAN logs.'}
 } finally { foreach($n in $names){[Environment]::SetEnvironmentVariable($n,$old[$n],'Process')} }
}
Write-Output 'Network profiles (Public profiles do not use the suggested Private firewall rule):'
Get-NetConnectionProfile | Select-Object InterfaceAlias,NetworkCategory | Format-Table -AutoSize
Write-Output 'Candidate IPv4 addresses: choose the adapter on the same private LAN as computer B:'
Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike '127.*' -and $_.IPAddress -notlike '169.254.*' } | ForEach-Object { Write-Output ("  {0} : http://{1}:{2}" -f $_.InterfaceAlias,$_.IPAddress,$BackendPort) }
Write-Output "Allow inbound TCP $BackendPort only on the Private profile and local subnet; do not disable Windows Firewall."
& (Join-Path $PSScriptRoot 'lan-device.ps1') -Action start -SdkRoot $SdkRoot -AvdName $AvdName -Port $Port -AdbPort $AdbPort -AvdHome $AvdHome -Apk $Apk
