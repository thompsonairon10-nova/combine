# ADB wireless-debugging auto-connect.
# Android wireless debugging advertises _adb-tls-connect._tcp via mDNS
# on whatever LAN/Wi-Fi the phone joins. This watcher discovers that
# endpoint every 20s and (re)connects adb to it if it is not already a
# live "device", and drops stale offline wireless entries. Works on
# ANY network the phone and this PC share. Logs transitions only.
$ErrorActionPreference = 'SilentlyContinue'
$adb = 'C:\Users\Watson\.nova-cli\platform-tools\platform-tools\adb.exe'
$logDir = 'C:\Users\Watson\.nova-cli\logs'
$logFile = Join-Path $logDir 'adb-autoconnect.log'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null

function Write-AdbLog([string]$text) {
    Add-Content -LiteralPath $logFile -Value "$(Get-Date -Format o) $text"
    # keep the log bounded
    try {
        if ((Get-Item $logFile).Length -gt 1MB) {
            $tail = Get-Content $logFile -Tail 200
            Set-Content -LiteralPath $logFile -Value $tail -Encoding UTF8
        }
    } catch {}
}

& $adb start-server 2>$null | Out-Null
Write-AdbLog 'adb-autoconnect watcher started.'

while ($true) {
    try {
        $mdns = & $adb mdns services 2>$null
        $endpoints = @()
        foreach ($line in @($mdns)) {
            if ($line -match '_adb-tls-connect\._tcp\s+(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}):(\d+)') {
                $endpoints += "$($Matches[1]):$($Matches[2])"
            }
        }

        $deviceLines = @(& $adb devices 2>$null | Select-Object -Skip 1)
        $liveEndpoints = @()
        foreach ($d in $deviceLines) {
            if ($d -match '^(\S+)\s+device\b') {
                $liveEndpoints += $Matches[1]
            }
        }

        foreach ($ep in $endpoints) {
            $already = $liveEndpoints -contains $ep
            if (-not $already) {
                # The mDNS-named entry may already be the live device for this endpoint.
                $out = (& $adb connect $ep 2>&1) -join ' '
                Write-AdbLog "connect $ep -> $out"
            }
        }

        # Drop stale offline wireless entries (never touch the USB serial).
        foreach ($d in $deviceLines) {
            if ($d -match '^(\S+)\s+offline\b') {
                $serial = $Matches[1]
                if ($serial -match '\.' -or $serial -match '_adb-tls') {
                    $out = (& $adb disconnect $serial 2>&1) -join ' '
                    Write-AdbLog "disconnect stale $serial -> $out"
                }
            }
        }
    } catch {
        Write-AdbLog "loop error: $($_.Exception.Message)"
    }
    Start-Sleep -Seconds 20
}
