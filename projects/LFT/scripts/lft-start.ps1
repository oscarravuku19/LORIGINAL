# LFT startup (S19). Starts PostgreSQL (service), the Python FastAPI service, the Java
# backend and (optionally) the frontend. Refuses to start a second instance of anything.
# The backend is pointed at the TEST database (lft_test) unless SPRING_DATASOURCE_URL
# is already set in the environment: starting against lft_db (production) is refused here
# and requires explicit manual operator action.
# No credentials are stored; LFT_DB_PASSWORD must already be in the environment.
#Usage: powershell -File scripts\lft-start.ps1 [-Component all|postgres|python|backend|frontend] [-WaitForHealth]
param(
    [ValidateSet('all', 'postgres', 'python', 'backend', 'frontend')]
    [string]$Component = 'all',
    [switch]$WaitForHealth
)
. (Join-Path $PSScriptRoot 'lft-common.ps1')

function Start-Postgres {
    if (Test-PortListening $Ports['Postgres']) {
        Write-Component 'PostgreSQL' 'HEALTHY' 'already listening (no second instance started)'
        return
    }
    $svc = Get-Service | Where-Object { $_.Name -like 'postgresql*' -and $_.Status -ne 'Running' } | Select-Object -First 1
    if ($svc) { Start-Service $svc.Name }
    for ($i = 0; $i -lt 30; $i++) {
        if (Test-PortListening $Ports['Postgres']) { break }
        Start-Sleep -Seconds 1
    }
    if (Test-PortListening $Ports['Postgres']) {
        Write-Component 'PostgreSQL' 'HEALTHY' "service $($svc.Name) listening on $($Ports['Postgres'])"
    } else {
        throw 'PostgreSQL did not come up; start it manually'
    }
}

function Start-Python {
    if (Test-PortListening $Ports['Python']) {
        Write-Component 'Python' 'HEALTHY' 'already listening (no second instance started)'
        return
    }
    $dir = Join-Path $Root 'python-services'
    $pythonExe = Join-Path $dir '.venv\Scripts\python.exe'
    if (-not (Test-Path $pythonExe)) {
        throw "LFT Python virtual environment not found at $pythonExe. Create it and install requirements.txt before starting Python."
    }
    $log = Join-Path $RunDir 'python.log'
    $err = Join-Path $RunDir 'python.err.log'
    $p = Start-Process -FilePath $pythonExe -ArgumentList '-m', 'uvicorn', 'app.main:app', '--host', '127.0.0.1', '--port', "$($Ports['Python'])" `
        -WorkingDirectory $dir -WindowStyle Hidden -RedirectStandardOutput $log -RedirectStandardError $err -PassThru
    Set-Content -Path (Join-Path $RunDir 'python.pid') -Value $p.Id
    Write-Component 'Python' 'STARTING' "pid $($p.Id), logs $log / $err (wait ~5 s, then scripts\lft-check.ps1)"
}

function Start-Backend {
    if (Test-PortListening $Ports['Backend']) {
        Write-Component 'Java backend' 'HEALTHY' 'already listening (no second instance started)'
        return
    }
    if (-not $env:LFT_DB_PASSWORD) {
        throw 'LFT_DB_PASSWORD is not set; the backend cannot start (it is never stored in this script).'
    }
    if (-not $env:SPRING_DATASOURCE_URL) {
        $env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://localhost:5432/lft_test'
        Write-Host 'SPRING_DATASOURCE_URL not set: defaulting to lft_test (the TEST database).'
    }
    if ($env:SPRING_DATASOURCE_URL -like '*lft_db*') {
        throw 'SPRING_DATASOURCE_URL points at lft_db (production). This script refuses to start the backend against production.'
    }
    $dir = Join-Path $Root 'backend'
    $log = Join-Path $RunDir 'backend.log'
    $p = Start-Process -FilePath 'powershell' -ArgumentList '-NoProfile', '-Command', "cd '$dir'; .\mvnw.cmd spring-boot:run *> '$log'" -WindowStyle Hidden -PassThru
    Set-Content -Path (Join-Path $RunDir 'backend.pid') -Value $p.Id
    Write-Component 'Java backend' 'STARTING' "pid $($p.Id), log $log (wait ~30 s for Flyway + context, then scripts\lft-check.ps1)"
}

function Start-Frontend {
    if (Test-PortListening $Ports['Frontend']) {
        Write-Component 'Frontend' 'HEALTHY' 'already listening (no second instance started)'
        return
    }
    $dir = Join-Path $Root 'frontend'
    if (-not (Test-Path (Join-Path $dir 'node_modules'))) { throw 'frontend\node_modules is missing; run npm install first' }
    $log = Join-Path $RunDir 'frontend.log'
    $p = Start-Process -FilePath 'powershell' -ArgumentList '-NoProfile', '-Command', "cd '$dir'; npm run dev *> '$log'" -WindowStyle Hidden -PassThru
    Set-Content -Path (Join-Path $RunDir 'frontend.pid') -Value $p.Id
    Write-Component 'Frontend' 'STARTING' "pid $($p.Id) on $($Ports['Frontend'])"
}

switch ($Component) {
    'postgres' { Start-Postgres }
    'python'   { Start-Python }
    'backend'  { Start-Backend }
    'frontend' { Start-Frontend }
    'all'      { Start-Postgres; Start-Python; Start-Backend; Start-Frontend }
}

if ($WaitForHealth) {
    Write-Host 'Waiting for health endpoints (up to 90 s)...'
    for ($i = 0; $i -lt 90; $i++) {
        $b = Get-Health "http://127.0.0.1:$($Ports['Backend'])/api/v1/system/health"
        $p = Get-Health "http://127.0.0.1:$($Ports['Python'])/health"
        if ($b.Ok -and $p.Ok) { Write-Host 'Both HEALTHY.'; break }
        Start-Sleep -Seconds 1
    }
    & (Join-Path $PSScriptRoot 'lft-check.ps1')
}
