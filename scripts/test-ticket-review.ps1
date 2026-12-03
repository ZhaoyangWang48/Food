param(
    [Parameter(Mandatory)][ValidatePattern('^[A-Za-z0-9_]+_test_[A-Za-z0-9_]+$')][string]$Database,
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9_.-]{3,40}$')][string]$Account,
    [ValidatePattern('^emulator-[0-9]+$')][string]$Serial = 'emulator-5554',
    [ValidatePattern('^[A-Za-z0-9_-]{1,48}$')][string]$RunId = [guid]::NewGuid().ToString('N')
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$localEnvironment = Join-Path $projectRoot '.local/dev-env.ps1'
if (Test-Path -LiteralPath $localEnvironment) { . $localEnvironment }
$adb = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe' } else { (Get-Command adb -ErrorAction Stop).Source }
$reviewPackage = 'com.yanxu.android.review'
$suite = 'com.yanxu.android.MealTicketRegressionTest'

# The app compares this public account identity with /accounts/me before creating the fixture.
$identitySql = "SELECT CONCAT(id,'@',UNIX_TIMESTAMP(created_at)) FROM app_accounts WHERE username='$Account' AND role='USER' AND status='ACTIVE';"
$identity = @($identitySql | docker compose exec -T mysql sh -c 'IFS= read -r MYSQL_PWD < /run/secrets/mysql_app_password; export MYSQL_PWD; exec mysql --batch --skip-column-names -uyanxu "$1"' ticket-review $Database)
if ($LASTEXITCODE -ne 0 -or $identity.Count -ne 1 -or $identity[0] -notmatch '^\d+@\d+$') {
    throw "The active review account was not found in $Database."
}
$stamp = $identity[0].Trim()
$runner = "$reviewPackage.test/androidx.test.runner.AndroidJUnitRunner"

function Invoke-TicketCase([string]$Method) {
    Write-Output "Running $Method for $RunId"
    $result = @(& $adb -s $Serial shell am instrument -w -e class "$suite#$Method" -e ticketReviewRun $RunId -e case $RunId -e ticketReviewAccount $Account -e ticketTestDatabase $Database -e ticketAccountStamp $stamp $runner)
    $exitCode = $LASTEXITCODE
    $result | Write-Output
    if ($exitCode -ne 0 -or -not ($result -match '^OK \(1 test\)\s*$')) { throw "Ticket regression failed in $Method." }
}

Invoke-TicketCase 'firstCreationSelectionsAndDraft'
& $adb -s $Serial shell am force-stop $reviewPackage
if ($LASTEXITCODE -ne 0) { throw 'The review process could not be stopped.' }
Invoke-TicketCase 'restoreDraftAfterForceStop'
Invoke-TicketCase 'cookingCompletedEntry'
Invoke-TicketCase 'savedRestoreAndLayout'

# The skip controls are intentionally visible only while the printer animation is playing.
$originalScale = (& $adb -s $Serial shell settings get global animator_duration_scale).Trim()
if ($LASTEXITCODE -ne 0) { throw 'The emulator animation scale could not be read.' }
$needsAnimation = $originalScale -match '^0(\.0+)?$'
try {
    if ($needsAnimation) {
        & $adb -s $Serial shell settings put global animator_duration_scale 1
        if ($LASTEXITCODE -ne 0) { throw 'The emulator animation scale could not be enabled.' }
    }
    Invoke-TicketCase 'historyListEntryAndSkip'
} finally {
    if ($needsAnimation) {
        & $adb -s $Serial shell settings put global animator_duration_scale $originalScale
        if ($LASTEXITCODE -ne 0) { throw 'The emulator animation scale could not be restored.' }
    }
}
Write-Output "Ticket evidence: /sdcard/Android/data/$reviewPackage/files/ticket-regression/$RunId"
