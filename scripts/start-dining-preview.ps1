param(
    [string]$AvdHome=$env:ANDROID_AVD_HOME,
    [string]$Sdk=$env:ANDROID_HOME,
    [string]$Apk='',
    [string]$AvdName='Yanxu_API_37',
    [switch]$Headless
)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
if(-not $Apk){$built=Join-Path $projectRoot 'android/app/build/outputs/apk/debug/app-debug.apk';$Apk=if(Test-Path -LiteralPath $built){$built}else{Join-Path $projectRoot 'deliverables/frontend-1.5.0/yanxu-1.5.0-emulator.apk'}}
if(-not $Sdk){$Sdk=if(Test-Path -LiteralPath 'X:/AndroidSdk'){'X:/AndroidSdk'}else{Join-Path $env:LOCALAPPDATA 'Android/Sdk'}}
$adb=Join-Path $Sdk 'platform-tools/adb.exe'
$emulator=Join-Path $Sdk 'emulator/emulator.exe'
$env:ANDROID_HOME=$Sdk
if($AvdHome){$env:ANDROID_AVD_HOME=$AvdHome}elseif(Test-Path -LiteralPath 'X:/AndroidAvd'){$env:ANDROID_AVD_HOME='X:/AndroidAvd'}
if(-not(Test-Path -LiteralPath $apk)){throw 'Preview APK is missing.'}
function Find-DiningPreviewEmulator{
    foreach($line in (& $adb devices)){
        if($line -match '^(emulator-\d+)\s+device$'){
            $serial=$Matches[1]
            if(@(& $adb -s $serial emu avd name 2>$null)[0] -eq $AvdName){return $serial}
        }
    }
}
$serial=Find-DiningPreviewEmulator
if(-not $serial){
    $arguments=@('-avd',$AvdName,'-gpu','swiftshader','-no-snapshot-load','-no-snapshot-save')
    $windowStyle='Normal'
    if($Headless){$arguments+='-no-window';$windowStyle='Hidden'}
    Start-Process -FilePath $emulator -ArgumentList $arguments -WindowStyle $windowStyle | Out-Null
}
$deadline=(Get-Date).AddSeconds(150)
do{
    $serial=Find-DiningPreviewEmulator
    $booted=$serial -and (([string](& $adb -s $serial shell getprop sys.boot_completed 2>$null)).Trim() -eq '1')
    if(-not $booted){Start-Sleep -Seconds 1}
}while(-not $booted -and (Get-Date) -lt $deadline)
if(-not $booted){throw 'Emulator is still starting. Please try the launcher again shortly.'}
& $adb -s $serial install -r $apk
if($LASTEXITCODE -ne 0){throw 'Preview installation failed. Existing app data was retained.'}
& $adb -s $serial shell am start -W -n com.yanxu.android/.DiningMotionPreviewActivity
if($LASTEXITCODE -ne 0){throw 'Could not open the dining preview.'}
Write-Output 'Realtime 3D dining preview is open. Docker and the backend are not required.'
