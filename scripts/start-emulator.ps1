param(
    [string]$Sdk='X:\AndroidSdk',
    [string]$AvdHome='X:\AndroidAvd',
    [ValidatePattern('^[A-Za-z0-9_.-]+$')][string]$AvdName='Yanxu_API_37'
)
$ErrorActionPreference='Stop'
$adb=Join-Path $Sdk 'platform-tools/adb.exe'
$emulator=Join-Path $Sdk 'emulator/emulator.exe'
$env:ANDROID_HOME=$Sdk
$env:ANDROID_AVD_HOME=$AvdHome
function Find-TargetDevice {
    foreach($line in (& $adb devices)) {
        if($line -match '^(emulator-\d+)\s+device$') {
            $device=$Matches[1]
            $name=@(& $adb -s $device emu avd name 2>$null)[0]
            if($name -eq $AvdName){return $device}
        }
    }
}
$serial=Find-TargetDevice
if(-not $serial) {
    # This launcher intentionally opens an interactive emulator window.
    Start-Process -FilePath $emulator -ArgumentList @('-avd',$AvdName,'-gpu','swiftshader','-no-snapshot-load','-no-snapshot-save') -WindowStyle Normal | Out-Null
}
$deadline=(Get-Date).AddSeconds(120)
do {
    $serial=Find-TargetDevice
    if($serial -and (([string](& $adb -s $serial shell getprop sys.boot_completed 2>$null)).Trim() -eq '1')){break}
    if((Get-Date) -ge $deadline){throw '模拟器仍在启动，请稍后重新运行此脚本。'}
    Start-Sleep -Seconds 1
} while($true)
& $adb -s $serial shell am start -n com.yanxu.android/.MainActivity
if($LASTEXITCODE -ne 0){throw '请先安装项目的 Android APK，再重新运行。'}
Write-Output "已打开 $AvdName 和宴序应用。请保持 Docker 与本地后端运行。"
