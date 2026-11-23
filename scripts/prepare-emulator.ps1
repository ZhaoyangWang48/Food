param(
    [string]$Serial,
    [ValidatePattern('^[A-Za-z0-9_.-]+$')][string]$AvdName,
    [string]$Sdk = $env:ANDROID_HOME,
    [switch]$OfflinePinyin,
    [string]$PinyinApk
)
$ErrorActionPreference = 'Stop'
$adb = if ($Sdk) { Join-Path $Sdk 'platform-tools/adb.exe' } else { (Get-Command adb).Source }
function Get-Emulators {
    foreach ($line in (& $adb devices)) {
        if ($line -match '^(emulator-\d+)\s+device$') { $Matches[1] }
    }
}
if ($AvdName -and $Serial) { throw 'Specify AvdName or Serial.' }
if ($AvdName) {
    if (!$Sdk) { $Sdk = Split-Path -Parent (Split-Path -Parent $adb) }
    $running = @(Get-Emulators | Where-Object { @(& $adb -s $_ emu avd name)[0] -eq $AvdName })
    if (!$running) {
        $emulator = Join-Path $Sdk 'emulator/emulator.exe'
        Start-Process $emulator -ArgumentList @('-avd',$AvdName,'-camera-back','virtualscene','-no-snapshot-load') -WindowStyle Hidden
    }
    $until = (Get-Date).AddMinutes(4)
    do {
        $Serial = Get-Emulators | Where-Object { @(& $adb -s $_ emu avd name)[0] -eq $AvdName } | Select-Object -First 1
        if ($Serial -and ((& $adb -s $Serial shell getprop sys.boot_completed) -join '').Trim() -eq '1') { break }
        if ((Get-Date) -ge $until) { throw 'AVD startup timed out.' }
        Start-Sleep -Seconds 2
    } while ($true)
}
$devices = @(Get-Emulators)
if (!$Serial -and $devices.Count -eq 1) { $Serial = $devices[0] }
if (!$Serial -or $Serial -notin $devices) { throw 'Select a running emulator with -Serial emulator-NNNN.' }
function DeviceShell([string[]]$Arguments) {
    $output = & $adb -s $Serial shell @Arguments
    if ($LASTEXITCODE -ne 0) { throw "adb shell failed ($Arguments): $output" }
    $output
}
function Install-OfflinePinyin {
    # Upstream 0.1.3 release assets, including the built-in Chinese Pinyin dictionary.
    $hashes = @{
        'x86_64' = 'aaeb569fc3e9e8ec532b0ea33be39ce77b143c8add824d172f17356ddc3b9ed2'
        'x86' = '21c472bac5ab257a3b67c423725220b2c9c8c3b560acdea1d705ad45021f4fc0'
        'arm64-v8a' = '8e5de1036aea1f55895b39b4fc25a2d563e7b0663fa2708c86598f81768b106d'
        'armeabi-v7a' = '0551b80a2d04150e68e1e923192368a9aa54f83e1715183a8197d9db94bd5219'
    }
    $abi = (DeviceShell @('getprop','ro.product.cpu.abi')).Trim()
    if (!$hashes.ContainsKey($abi)) { throw "No pinned offline keyboard for $abi." }
    $filename = "org.fcitx.fcitx5.android-0.1.3-0-g048f581c-$abi-release.apk"
    $apk = $PinyinApk
    if (!$apk) {
        $cache = Join-Path (Split-Path -Parent $PSScriptRoot) '.local/emulator-ime'
        New-Item -ItemType Directory -Path $cache -Force | Out-Null
        $apk = Join-Path $cache $filename
        if (!(Test-Path -LiteralPath $apk) -or (Get-FileHash -LiteralPath $apk).Hash -ne $hashes[$abi]) {
            $download = Join-Path $cache ([Guid]::NewGuid().ToString('N') + '.tmp')
            try {
                $url = "https://github.com/fcitx5-android/fcitx5-android/releases/download/0.1.3/$filename"
                Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $download -TimeoutSec 180
                if ((Get-FileHash -LiteralPath $download).Hash -ne $hashes[$abi]) { throw 'Offline keyboard checksum mismatch.' }
                Move-Item -LiteralPath $download -Destination $apk -Force
            } finally {
                if (Test-Path -LiteralPath $download) { Remove-Item -LiteralPath $download }
            }
        }
    }
    if ((Get-FileHash -LiteralPath $apk).Hash -ne $hashes[$abi]) { throw "Expected the official Fcitx5 0.1.3 APK for $abi." }
    & $adb -s $Serial install -r $apk
    if ($LASTEXITCODE -ne 0) { throw 'Offline keyboard installation failed.' }
}

DeviceShell @('settings','put','secure','show_ime_with_hard_keyboard','1')
if ($OfflinePinyin -or $PinyinApk) {
    $matchIme = '^org\.fcitx\.fcitx5\.android/'
    # "ime list -a" includes installed but disabled keyboards.
    $installed = DeviceShell @('ime','list','-a','-s') | Where-Object { $_ -match $matchIme }
    if ($PinyinApk -or !$installed) { Install-OfflinePinyin }
} else {
    $matchIme = '^(com\.google\.android\.inputmethod\.latin|com\.android\.inputmethod\.pinyin|org\.fcitx\.fcitx5\.android)/'
}
$ime = DeviceShell @('ime','list','-a','-s') | Where-Object { $_ -match $matchIme } | Select-Object -First 1
if (!$ime) { throw 'No Chinese keyboard found. Run with -OfflinePinyin to install the bundled-dictionary keyboard on this emulator.' }
DeviceShell @('ime','enable',$ime.Trim())
DeviceShell @('ime','set',$ime.Trim())
$commands = & $adb -s $Serial shell cmd locale help
if ($commands -match 'set-device-locale') {
    $locales = @(DeviceShell @('cmd','locale','list-device-locales'))
    $chinese = @('zh-Hans-CN','zh-CN') | Where-Object { $_ -in $locales } | Select-Object -First 1
    if (!$chinese) { throw 'The AVD image does not include Simplified Chinese.' }
    DeviceShell @('cmd','locale','set-device-locale',$chinese)
} else {
    DeviceShell @('am','start','-a','android.settings.LOCALE_SETTINGS')
    Write-Output 'Choose Simplified Chinese as the device language.'
}
Write-Output "Configured $Serial with $ime"
if ($ime -match 'com.google.android.inputmethod.latin/') {
    Write-Output 'If Gboard waits for a language pack, rerun with -OfflinePinyin for an offline dictionary.'
}
