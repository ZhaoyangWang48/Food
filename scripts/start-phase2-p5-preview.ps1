param([switch]$OpenEmulator)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$bundle=Join-Path $projectRoot 'deliverables/phase2-p5'
$jar=Join-Path $bundle 'yanxu-api-1.3.0.jar'
$apk=Join-Path $bundle 'yanxu-1.3.0-emulator.apk'
$runtime=Join-Path $projectRoot '.local/phase2-p5-runtime'
$java='X:\Java JDK 21\bin\java.exe'
$adb='X:\AndroidSdk\platform-tools\adb.exe'
$emulator='X:\AndroidSdk\emulator\emulator.exe'
$database='yanxu_p5_demo_20261005'
$port=8085
New-Item -ItemType Directory -Path $runtime -Force | Out-Null
foreach($required in @($jar,$apk,$java,(Join-Path $projectRoot '.local/mysql-app-password.txt'))){if(-not(Test-Path -LiteralPath $required)){throw "Missing required file: $required"}}
# Reuse only this project's existing containers and their persistent volumes.
& docker info --format '{{.ServerVersion}}' 2>$null | Out-Null
if($LASTEXITCODE -ne 0){throw 'Please open Docker Desktop, wait until it is running, then launch again.'}
foreach($container in @('yanxu-mysql-1','yanxu-redis-1','yanxu-seaweedfs-1')){
    $running=& docker inspect --format '{{.State.Running}}' $container 2>$null
    if($LASTEXITCODE -ne 0){throw "Project container $container is missing. Existing data has not been reset."}
    if($running -ne 'true'){
        & docker start $container | Out-Null
        if($LASTEXITCODE -ne 0){throw "Could not start $container. Check Docker Desktop."}
    }
}
$listener=Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if($listener){
    $owner=Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)"
    if(-not $owner -or $owner.CommandLine -notlike "*$jar*"){throw 'Port 8085 is used by a different service. It has not been stopped.'}
}else{
    $env:YANXU_DB_PASSWORD=[IO.File]::ReadAllText((Join-Path $projectRoot '.local/mysql-app-password.txt')).Trim()
    $env:SPRING_DATASOURCE_URL="jdbc:mysql://127.0.0.1:3507/${database}?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
    $env:YANXU_AI_PROVIDER=if([string]::IsNullOrWhiteSpace($env:YANXU_KIMI_API_KEY)){'none'}else{'openai'}
    $env:YANXU_STORAGE_ENABLED='false'
    $access=Join-Path $projectRoot '.local/s3-access-key.txt'
    $secret=Join-Path $projectRoot '.local/s3-secret-key.txt'
    if((Test-Path -LiteralPath $access) -and (Test-Path -LiteralPath $secret)){
        $env:YANXU_STORAGE_ENABLED='true'
        $env:YANXU_S3_ACCESS_KEY=[IO.File]::ReadAllText($access).Trim()
        $env:YANXU_S3_SECRET_KEY=[IO.File]::ReadAllText($secret).Trim()
    }
    $server=Start-Process -FilePath $java -ArgumentList @('-Xmx512m','-Dfile.encoding=UTF-8','-jar',('"{0}"' -f $jar),"--server.port=$port",'--server.address=127.0.0.1','--yanxu.market.refresh.enabled=true') -WorkingDirectory $projectRoot -WindowStyle Hidden -RedirectStandardOutput (Join-Path $runtime 'backend.log') -RedirectStandardError (Join-Path $runtime 'backend-error.log') -PassThru
    @{pid=$server.Id;port=$port;database=$database;jar=$jar;startedAt=(Get-Date).ToString('o')} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runtime 'server.json') -Encoding UTF8
    Remove-Item Env:\YANXU_DB_PASSWORD,Env:\YANXU_S3_ACCESS_KEY,Env:\YANXU_S3_SECRET_KEY -ErrorAction SilentlyContinue
}
$ready=$false
$deadline=(Get-Date).AddSeconds(45)
do{
    try{$ready=(Invoke-RestMethod "http://127.0.0.1:$port/actuator/health" -TimeoutSec 2).status -eq 'UP'}catch{}
    if(-not $ready){Start-Sleep -Milliseconds 500}
}while(-not $ready -and (Get-Date) -lt $deadline)
if(-not $ready){throw "Backend is not ready. Keep Docker running and inspect $runtime\backend.log"}
Write-Output 'P1-P5 service ready: http://127.0.0.1:8085 (separate demo database).'
if(-not $OpenEmulator){return}
$env:ANDROID_HOME='X:\AndroidSdk'
$env:ANDROID_AVD_HOME='X:\AndroidAvd'
function Find-FoodEmulator{
    foreach($line in (& $adb devices)){
        if($line -match '^(emulator-\d+)\s+device$'){
            $serial=$Matches[1]
            $avd=@(& $adb -s $serial emu avd name 2>$null)[0]
            if($avd -eq 'Yanxu_API_37'){return $serial}
        }
    }
}
$serial=Find-FoodEmulator
if(-not $serial){
    # OpenEmulator is the user's explicit request for the interactive emulator window.
    Start-Process -FilePath $emulator -ArgumentList @('-avd','Yanxu_API_37','-gpu','swiftshader','-no-snapshot-load','-no-snapshot-save') -WindowStyle Normal | Out-Null
}
$deadline=(Get-Date).AddSeconds(150)
do{
    $serial=Find-FoodEmulator
    $booted=$serial -and (([string](& $adb -s $serial shell getprop sys.boot_completed 2>$null)).Trim() -eq '1')
    if(-not $booted){Start-Sleep -Seconds 1}
}while(-not $booted -and (Get-Date) -lt $deadline)
if(-not $booted){throw 'Emulator is still starting. Run this launcher again in a moment.'}
& $adb -s $serial install -r $apk
if($LASTEXITCODE -ne 0){throw 'APK installation failed; existing app data was not cleared.'}
$apiLevel=[int]([string](& $adb -s $serial shell getprop ro.build.version.sdk)).Trim()
if($apiLevel -ge 37){& $adb -s $serial shell pm grant com.yanxu.android android.permission.ACCESS_LOCAL_NETWORK}
& $adb -s $serial shell am start -n com.yanxu.android/.MainActivity
if($LASTEXITCODE -ne 0){throw 'Could not open the app.'}
Write-Output 'Version 1.3.0 is open. Keep Docker and the backend running while trying it.'
