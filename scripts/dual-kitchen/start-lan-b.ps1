param([Parameter(Mandatory=$true)][string]$SdkRoot,[Parameter(Mandatory=$true)][string]$AvdName,[ValidateRange(5554,5680)][int]$Port=5578,[int]$AdbPort=5042,[string]$AvdHome='',[string]$Apk='',[switch]$Headless)
$ErrorActionPreference='Stop'
& (Join-Path $PSScriptRoot 'lan-device.ps1') -Action start -SdkRoot $SdkRoot -AvdName $AvdName -Port $Port -AdbPort $AdbPort -AvdHome $AvdHome -Apk $Apk -Headless:$Headless
