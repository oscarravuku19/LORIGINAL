# LFT shutdown (S19). Stops ONLY the processes started by scripts\lft-start.ps1 (pids
# recorded in %TEMP%\lft-run) and, with -IncludePostgres, the Windows service.
# It never kills processes it did not record (no pid guessing, no name matching).
#Usage: powershell -File scripts\lft-stop.ps1 [-IncludePostgres]
param([switch]$IncludePostgres)
. (Join-Path $PSScriptRoot 'lft-common.ps1')

# Return descendants in leaf-first order so nested PowerShell/Maven/npm wrappers
# cannot leave Java, Node or Uvicorn running after their parent shell is stopped.
function Get-DescendantProcessIds([int]$ParentId, [object[]]$Snapshot) {
    $children = @($Snapshot | Where-Object { [int]$_.ParentProcessId -eq $ParentId })
    foreach ($child in $children) {
        Get-DescendantProcessIds -ParentId ([int]$child.ProcessId) -Snapshot $Snapshot
        [int]$child.ProcessId
    }
}

foreach ($name in 'backend', 'python', 'frontend') {
    $f = Join-Path $RunDir "$name.pid"
    $id = 0
    if (Test-Path $f) { [int]::TryParse((Get-Content $f -ErrorAction SilentlyContinue).Trim(), [ref]$id) | Out-Null }
    if ($id -gt 0 -and (Get-Process -Id $id -ErrorAction SilentlyContinue)) {
        $stoppedChildren = 0
        # Refresh the process snapshot to catch nested wrappers and descendants spawned during shutdown.
        for ($pass = 0; $pass -lt 5; $pass++) {
            $snapshot = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue)
            $descendants = @(Get-DescendantProcessIds -ParentId $id -Snapshot $snapshot)
            if ($descendants.Count -eq 0) { break }
            foreach ($childId in $descendants) {
                if (Get-Process -Id $childId -ErrorAction SilentlyContinue) {
                    Stop-Process -Id $childId -Force -ErrorAction SilentlyContinue
                    $stoppedChildren++
                }
            }
            Start-Sleep -Milliseconds 200
        }
        Stop-Process -Id $id -Force -ErrorAction SilentlyContinue
        Write-Component $name 'STOPPED' "pid $id and $stoppedChildren descendant process(es) stopped"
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
