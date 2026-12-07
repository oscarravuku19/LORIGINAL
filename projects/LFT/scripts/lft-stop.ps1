# LFT shutdown (S19). Stops ONLY the processes started by scripts\lft-start.ps1 (pids
# recorded in %TEMP%\lft-run) and, with -IncludePostgres, the Windows service.
# It never kills processes it did not record (no pid guessing, no name matching).
#Usage: powershell -File scripts\lft-stop.ps1 [-IncludePostgres]
param([switch]$IncludePostgres)
. (Join-Path $PSScriptRoot 'lft-common.ps1')

foreach ($name in 'backend', 'python', 'frontend') {
    $f = Join-Path $RunDir "$name.pid"
    $id = 0
    if (Test-Path $f) { [int]::TryParse((Get-Content $f -ErrorAction SilentlyContinue).Trim(), [ref]$id) | Out-Null }
    if ($id -gt 0 -and (Get-Process -Id $id -ErrorAction SilentlyContinue)) {
        # the recorded pid is the wrapper shell; stop its children (java/node/uvicorn) first
        Get-CimInstance Win32_Process -Filter "ParentProcessId = $id" -ErrorAction SilentlyContinue |
            ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
        Stop-Process -Id $id -Force -ErrorAction SilentlyContinue
        Write-Component $name 'STOPPED' "pid $id stopped"
    } else {
        Write-Component $name 'UNAVAILABLE' 'no recorded running instance'
    }
    Remove-Item $f -ErrorAction SilentlyContinue
}

if ($IncludePostgres) {
    $svc = Get-Service | Where-Object { $_.Name -like 'postgresql*' -and $_.Status -eq 'Running' } | Select-Object -First 1
    if ($svc) {
        Stop-Service $svc.Name
        Write-Component 'PostgreSQL' 'STOPPED' "service $($svc.Name) stopped"
    }
} else {
    Write-Component 'PostgreSQL' 'HEALTHY' 'left running (use -IncludePostgres to stop it too)'
}
