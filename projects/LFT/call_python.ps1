$json = '{"symbol":"EURUSD","timeframe":"H1","bars":[{"open_time":"2026-11-01T00:00:00Z","open":"1.08500000","high":"1.08550000","low":"1.08450000","close":"1.08520000","tick_volume":100},{"open_time":"2026-11-01T01:00:00Z","open":"1.08520000","high":"1.08570000","low":"1.08470000","close":"1.08540000","tick_volume":110},{"open_time":"2026-11-01T02:00:00Z","open":"1.08540000","high":"1.08590000","low":"1.08490000","close":"1.08560000","tick_volume":90}],"ema_periods":[20,50,200],"rsi_period":14,"atr_period":14,"adx_period":14,"swing_lookback":5}'

try {
    $response = Invoke-WebRequest -Uri "http://localhost:8000/analysis/compute" -Method POST -ContentType "application/json" -Body $json -UseBasicParsing -ErrorAction Stop
    Write-Output "HTTP_STATUS=$($response.StatusCode)"
    Write-Output "BODY_START"
    Write-Output $response.Content
    Write-Output "BODY_END"
} catch {
    if ($_.Exception.Response) {
        $statusCode = $_.Exception.Response.StatusCode.value__
        Write-Output "HTTP_STATUS=$statusCode"
        $stream = $_.Exception.Response.GetResponseStream()
        $reader = New-Object System.IO.StreamReader($stream)
        $body = $reader.ReadToEnd()
        Write-Output "BODY_START"
        Write-Output $body
        Write-Output "BODY_END"
    } else {
        Write-Output "CONNECTION_ERROR=$($_.Exception.Message)"
    }
}
