# Shared helpers for the LFT start/stop/check scripts.
# No credentials are stored or printed here; the database password must be in
# the environment (LFT_DB_PASSWORD) before the backend is started.
#Requires -Version 5.1

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$script:Root = Split-Path -Parent $PSScriptRoot          # repository root (scripts/ is one level below)
$script:RunDir = Join-Path $env:TEMP 'lft-run'
if (-not (Test-Path $RunDir)) { New-Item -ItemType Directory -Path $RunDir | Out-Null }

$Ports = @{ Backend = 8080; Python = 8000; Frontend = 5173; Postgres = 5432 }

function Get-PidOf([string]$name) {
    $f = Join-Path $RunDir "$name.pid"
    if (Test-Path $f) {
        $v = (Get-Content $f -ErrorAction SilentlyContinue).Trim()
        $p = 0
        if ([int]::TryParse($v, [ref]$p) -and $p -gt 0) { return $p }
    }
    return 0
}

function Test-PortListening([int]$port) {
    return [bool](Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue)
}

function Get-Health([string]$url) {
    try {
        $r = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 5
        return [pscustomobject]@{ Ok = ($r.StatusCode -eq 200); Status = $r.StatusCode; Body = [string]$r.Content }
    } catch {
        return [pscustomobject]@{ Ok = $false; Status = 0; Body = $_.Exception.Message }
    }
}

function Write-Component([string]$name, [string]$status, [string]$detail) {
    '{0,-16} {1,-12} {2}' -f $name, $status, $detail
}

# State vocabulary (S19): STARTING | HEALTHY | DEGRADED | UNAVAILABLE | BLOCKED.
# Nothing missing is ever reported as healthy.
function Get-OverallState([hashtable]$states) {
    if ($states.ContainsValue('UNAVAILABLE')) { return 'UNAVAILABLE' }
    if ($states.ContainsValue('DEGRADED'))    { return 'DEGRADED' }
    if ($states.ContainsValue('STARTING'))    { return 'STARTING' }
    if ($states.ContainsValue('BLOCKED'))     { return 'BLOCKED' }
    return 'HEALTHY'
}
