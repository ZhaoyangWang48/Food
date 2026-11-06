function Test-YanxuDocker {
    # Windows PowerShell turns native stderr into terminating errors under Stop.
    # Use Process directly so a stopped daemon is an expected false result.
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = (Get-Command docker.exe -ErrorAction Stop).Source
    $info.Arguments = 'info --format {{.ServerVersion}}'
    $info.UseShellExecute = $false
    $info.CreateNoWindow = $true
    $info.RedirectStandardOutput = $true
    $info.RedirectStandardError = $true
    $process = New-Object System.Diagnostics.Process
    $process.StartInfo = $info
    try {
        [void]$process.Start()
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit(10000)) { $process.Kill(); $process.WaitForExit(); return $false }
        return ($process.ExitCode -eq 0)
    } finally { $process.Dispose() }
}

function Start-YanxuDocker {
    Write-Host 'Checking Docker...'
    if (Test-YanxuDocker) { return }
    $desktop = Join-Path $env:ProgramFiles 'Docker\Docker\Docker Desktop.exe'
    if (-not (Test-Path -LiteralPath $desktop)) { throw 'Docker Desktop is not installed at the expected location.' }
    Write-Host 'Starting Docker Desktop; waiting for its engine (up to 3 minutes)...'
    Start-Process -FilePath $desktop -WindowStyle Hidden | Out-Null
    $deadline = (Get-Date).AddMinutes(3)
    do {
        Start-Sleep -Seconds 3
        if (Test-YanxuDocker) { Write-Host 'Docker is ready.'; return }
    } while ((Get-Date) -lt $deadline)
    throw 'Docker Desktop did not become ready. Open Docker Desktop to inspect its WSL/engine status, then retry.'
}
