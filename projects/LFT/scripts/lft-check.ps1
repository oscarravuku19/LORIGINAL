# LFT status check (S19). Read-only: TCP listeners, HTTP health of the backend and the
# Python service, and the MT5 connection as reported by Python. No credentials required.
#Usage: powershell -File scripts\lft-check.ps1
. (Join-Path $PSScriptRoot 'lft-common.ps1')

Write-Host "== LFT component check $(Get-Date -Format u) =="
$states = @{}

if (Test-PortListening $Ports['Postgres']) {
    Write-Component 'PostgreSQL' 'HEALTHY' "listening on $($Ports['Postgres'])"
    $states['postgres'] = 'HEALTHY'
} else {
    Write-Component 'PostgreSQL' 'UNAVAILABLE' "nothing listening on $($Ports['Postgres'])"
    $states['postgres'] = 'UNAVAILABLE'
}

$backendUrl = "http://127.0.0.1:$($Ports['Backend'])/api/v1/system/health"
if (Test-PortListening $Ports['Backend']) {
    $h = Get-Health $backendUrl
    if ($h.Ok) {
        Write-Component 'Java backend' 'HEALTHY' 'GET /api/v1/system/health -> 200'
        $states['backend'] = 'HEALTHY'
    } else {
        Write-Component 'Java backend' 'STARTING' "port open but health check failed: $($h.Body)"
        $states['backend'] = 'STARTING'
    }
} else {
    Write-Component 'Java backend' 'UNAVAILABLE' "nothing listening on $($Ports['Backend'])"
    $states['backend'] = 'UNAVAILABLE'
}

if (Test-PortListening $Ports['Python']) {
    $h = Get-Health "http://127.0.0.1:$($Ports['Python'])/health"
    if ($h.Ok) {
        Write-Component 'Python' 'HEALTHY' 'GET /health -> 200'
        $states['python'] = 'HEALTHY'
        try {
            $mt5 = Invoke-RestMethod -Uri "http://127.0.0.1:$($Ports['Python'])/mt5/status" -TimeoutSec 5
            $connected = [bool]$mt5.connected
            Write-Component 'MT5' $(if ($connected) { 'HEALTHY' } else { 'DEGRADED' }) "connected=$connected $($mt5.message)"
            $states['mt5'] = if ($connected) { 'HEALTHY' } else { 'DEGRADED' }
        } catch {
            Write-Component 'MT5' 'UNAVAILABLE' "GET /mt5/status failed: $($_.Exception.Message)"
            $states['mt5'] = 'UNAVAILABLE'
        }
    } else {
        Write-Component 'Python' 'STARTING' "port open but /health failed: $($h.Body)"
        $states['python'] = 'STARTING'
    }
} else {
    Write-Component 'Python' 'UNAVAILABLE' "nothing listening on $($Ports['Python'])"
    $states['python'] = 'UNAVAILABLE'
    Write-Component 'MT5' 'UNAVAILABLE' 'unknown: the Python service is down'
    $states['mt5'] = 'UNAVAILABLE'
}

if (Test-PortListening $Ports['Frontend']) {
    Write-Component 'Frontend' 'HEALTHY' "listening on $($Ports['Frontend'])"
    $states['frontend'] = 'HEALTHY'
} else {
    Write-Component 'Frontend' 'UNAVAILABLE' "nothing listening on $($Ports['Frontend']) (not started?)"
    $states['frontend'] = 'UNAVAILABLE'
}

# Execution is BLOCKED unless an operator enabled it; these scripts never enable it.
# Execution readiness is deliberately separate from application/service health.
# A healthy stack can correctly have trading execution BLOCKED by default.
Write-Component 'Execution readiness' 'BLOCKED' 'demo orders disabled unless LFT_EXECUTION_DEMO_ORDERS_ENABLED=true (these scripts never set it)'

$overall = Get-OverallState $states
Write-Host ''
Write-Host "Application health: $overall"
Write-Host 'Execution readiness: BLOCKED (safety default)'
if ($overall -ne 'HEALTHY') {
    Write-Host 'Troubleshooting:'
    Write-Host '  PostgreSQL UNAVAILABLE -> start the Windows service or: powershell -File scripts\lft-start.ps1 -Component postgres'
    Write-Host '  Backend UNAVAILABLE    -> powershell -File scripts\lft-start.ps1 -Component backend (needs LFT_DB_PASSWORD; defaults to lft_test)'
    Write-Host '  Backend STARTING       -> wait ~30 s (Flyway + Spring context), then re-run the check'
    Write-Host '  Python UNAVAILABLE      -> powershell -File scripts\lft-start.ps1 -Component python (MT5 terminal must be logged in)'
    Write-Host '  MT5 DEGRADED           -> connect the MetaQuotes-Demo account in the MT5 terminal, then re-run the check'
    Write-Host '  Health URLs: backend http://127.0.0.1:8080/api/v1/system/health ; monitor /api/v1/system/monitor ; python http://127.0.0.1:8000/health'
}
exit $(if ($overall -eq 'UNAVAILABLE') { 1 } else { 0 })
