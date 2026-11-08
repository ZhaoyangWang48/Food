param(
 [Parameter(Mandatory=$true)][ValidateSet('start','stop')][string]$Action,
 [Parameter(Mandatory=$true)][string]$SdkRoot,
 [Parameter(Mandatory=$true)][string]$AvdName,
 [Parameter(Mandatory=$true)][ValidateRange(5554,5680)][int]$Port,
 [int]$AdbPort=5042, [string]$AvdHome='', [string]$Apk='', [switch]$Headless,
 [string]$ExpectedApkSha256='746C175F1E26749CDC09F5F968221B856B8E119CCB00D2F6CCC14714711F32F6'
)
$ErrorActionPreference='Stop'
if ($Port % 2 -ne 0) { throw 'Emulator console port must be even.' }
$adb=Join-Path $SdkRoot 'platform-tools\adb.exe'
$emulator=Join-Path $SdkRoot 'emulator\emulator.exe'
if (!(Test-Path -LiteralPath $adb) -or !(Test-Path -LiteralPath $emulator)) { throw 'Android SDK platform-tools and emulator are required.' }
if ($AvdHome) {
 $env:ANDROID_AVD_HOME=$AvdHome
 $runtime=Join-Path $AvdHome '.yanxu-runtime'
 if ($Action -eq 'start') { New-Item -ItemType Directory -Force $runtime,(Join-Path $runtime 'tmp') | Out-Null }
 $env:ANDROID_USER_HOME=$runtime; $env:ANDROID_EMULATOR_HOME=$runtime
 $env:TEMP=Join-Path $runtime 'tmp'; $env:TMP=$env:TEMP
}
$env:ANDROID_HOME=$SdkRoot; $env:ANDROID_SDK_ROOT=$SdkRoot
$env:ANDROID_ADB_SERVER_PORT="$AdbPort"; $env:ADB_SERVER_SOCKET="tcp:localhost:$AdbPort"
$serial="emulator-$Port"
$listener=Get-NetTCPConnection -State Listen -LocalPort $AdbPort -ErrorAction SilentlyContinue
if ($listener) {
 $owner=Get-CimInstance Win32_Process -Filter "ProcessId=$($listener[0].OwningProcess)"
 if ($owner.Name -ne 'adb.exe' -or ![string]::Equals([IO.Path]::GetFullPath($owner.ExecutablePath),[IO.Path]::GetFullPath($adb),[StringComparison]::OrdinalIgnoreCase)) { throw 'ADB port belongs to another process; choose another AdbPort.' }
} elseif ($Action -eq 'stop') { Write-Output 'ADB is not running; nothing stopped.'; return }
& $adb -P $AdbPort start-server | Out-Null
if ($LASTEXITCODE -ne 0) { throw 'ADB server failed.' }
$devices=@(& $adb -P $AdbPort devices)
$present=@($devices | Where-Object { $_ -match "^$serial\s" }).Count -gt 0
if ($present) {
 $identity=(& $adb -P $AdbPort -s $serial shell getprop ro.boot.qemu.avd_name | Out-String).Trim()
 if ($identity -ne $AvdName) { throw "Cannot verify $serial as $AvdName (actual: $identity); no change made." }
}
if ($Action -eq 'stop') {
 if ($present) { & $adb -P $AdbPort -s $serial emu kill; if ($LASTEXITCODE -ne 0) { throw 'Emulator stop failed.' } }
 Write-Output "Stopped only $serial / $AvdName; data retained."; return
}
if (!$present) {
 if (Get-NetTCPConnection -State Listen -LocalPort @($Port,($Port+1)) -ErrorAction SilentlyContinue) { throw 'Emulator port occupied.' }
 $available=@(& $emulator -list-avds)
 if ($available -notcontains $AvdName) { throw "AVD $AvdName not found; prepare it in Android Studio first." }
 $arguments=@('-avd',$AvdName,'-port',"$Port",'-no-snapshot','-no-audio','-no-boot-anim')
 if ($Headless) { $arguments+=@('-no-window','-gpu','swiftshader_indirect') }
 Start-Process -FilePath $emulator -ArgumentList $arguments -WindowStyle $(if($Headless){'Hidden'}else{'Normal'}) | Out-Null
 for ($i=0;$i -lt 300;$i++) {
  $old=$ErrorActionPreference; try { $ErrorActionPreference='Continue'; $boot=(& $adb -P $AdbPort -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim() } finally { $ErrorActionPreference=$old }
  if ($boot -eq '1') { break }; Start-Sleep -Seconds 2
 }
 if ($boot -ne '1') { throw "Timed out waiting for $serial." }
 $identity=(& $adb -P $AdbPort -s $serial shell getprop ro.boot.qemu.avd_name | Out-String).Trim()
 if ($identity -ne $AvdName) { throw 'Unexpected AVD identity; no install performed.' }
}
if ($Apk) {
 if (!(Test-Path -LiteralPath $Apk)) { throw 'APK not found.' }
 if ((Get-FileHash -Algorithm SHA256 -LiteralPath $Apk).Hash -ne $ExpectedApkSha256) { throw 'APK hash does not match the configured paired version.' }
 & $adb -P $AdbPort -s $serial install -r --no-streaming $Apk
 if ($LASTEXITCODE -ne 0) { throw 'APK installation failed; existing app data was not cleared.' }
}
$packagePaths=@(& $adb -P $AdbPort -s $serial shell pm path com.yanxu.android)
$base=@($packagePaths | Where-Object { $_ -match '^package:/data/app/[^ ]+/base\.apk\s*$' })
if ($base.Count -ne 1) { throw 'Cannot identify the installed base APK; specify the verified -Apk.' }
$devicePath=($base[0] -replace '^package:','').Trim()
$sum=(& $adb -P $AdbPort -s $serial shell sha256sum $devicePath | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $sum -notmatch ('^'+$ExpectedApkSha256+'\s')) { throw 'Installed APK does not match the paired version; specify the verified -Apk.' }
Write-Output "Verified installed APK SHA-256: $ExpectedApkSha256"
& $adb -P $AdbPort -s $serial shell am start -n com.yanxu.android/.MainActivity
if ($LASTEXITCODE -ne 0) { throw 'Application unavailable; specify -Apk to install the verified package.' }
$existingReverse=@(& $adb -P $AdbPort -s $serial reverse --list)
if ($existingReverse.Count -gt 0) { Write-Warning "This device already has adb reverse rules; LAN validation must remove or avoid them: $($existingReverse -join '; ')" }
Write-Output "Ready: $serial / $AvdName. Set A's LAN URL in My > Connection and version. This script did not configure adb reverse."
