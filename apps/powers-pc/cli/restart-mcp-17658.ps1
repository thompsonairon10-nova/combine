$ErrorActionPreference='Stop'
$out = 'C:\Users\Watson\NovaCLI\nova-terminal\logs\restart-mcp-17658-result.txt'
New-Item -ItemType Directory -Force -Path (Split-Path $out) | Out-Null
function Log($m){ $m | Tee-Object -FilePath $out -Append }
Remove-Item $out -ErrorAction SilentlyContinue
Start-Sleep -Seconds 2

# 1. Verify listener on 17658
$conns = Get-NetTCPConnection -LocalPort 17658 -State Listen -ErrorAction SilentlyContinue
if (-not $conns) { Log 'FAIL: no listener on port 17658'; exit 1 }
$pidToKill = $conns[0].OwningProcess
Log "Listener PID on 17658: $pidToKill"
if ($pidToKill -ne 17092) { Log "FAIL: expected PID 17092, got $pidToKill"; exit 1 }

# 2. Verify command line
$cmdline = (Get-CimInstance Win32_Process -Filter "ProcessId=$pidToKill").CommandLine
Log "CommandLine: $cmdline"
if ($cmdline -notmatch 'nova-powers-mcp\.mjs') { Log 'FAIL: command line does not identify nova-powers-mcp.mjs'; exit 1 }

# 3. Stop that exact process
Stop-Process -Id $pidToKill -Force
Start-Sleep -Seconds 2
if (Get-Process -Id $pidToKill -ErrorAction SilentlyContinue) { Log 'FAIL: process still alive'; exit 1 }
Log "Stopped PID $pidToKill"

# 4. Start replacement, hidden, logs in logs folder
$logs = 'C:\Users\Watson\NovaCLI\nova-terminal\logs'
$p = Start-Process -FilePath 'node' -ArgumentList 'C:\Users\Watson\NovaCLI\nova-terminal\nova-powers-mcp.mjs','start' -WorkingDirectory 'C:\Users\Watson\NovaCLI\nova-terminal' -WindowStyle Hidden -RedirectStandardOutput "$logs\mcp-stdout.log" -RedirectStandardError "$logs\mcp-stderr.log" -PassThru
Log "Started node PID: $($p.Id)"

# 5. Verify health
$health = 'no-response'
foreach ($i in 1..15) {
  Start-Sleep -Seconds 1
  try { $health = (Invoke-WebRequest -Uri 'http://127.0.0.1:17658/health' -UseBasicParsing -TimeoutSec 2).Content; break } catch {}
}
Log "Health: $health"

# Final listener
$final = Get-NetTCPConnection -LocalPort 17658 -State Listen -ErrorAction SilentlyContinue
if ($final) { Log "Final listener PID: $($final[0].OwningProcess)" } else { Log 'FAIL: no listener after restart' }
