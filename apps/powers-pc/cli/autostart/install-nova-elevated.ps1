# One-time installer for Nova's elevated runtime (2026-12-09).
# MUST be run elevated (UAC). Registers the logon task with highest
# privileges, retires the user-level MCP + keepalive/worker, and starts
# the elevated supervisor. The NOVA1 stream/pairing listener is untouched.
param()

$ErrorActionPreference = 'Stop'
$store = Join-Path $env:USERPROFILE '.nova-cli'
$logDir = Join-Path $store 'logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$done = Join-Path $store 'install-nova-elevated.done'
$taskName = 'Nova Elevated Runtime'
$user = "$env:USERDOMAIN\$env:USERNAME"
$ps = 'C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe'
$supervisor = 'C:\Users\Watson\.nova-cli\startup\start-nova-elevated.ps1'

try {
  $action = New-ScheduledTaskAction -Execute $ps `
    -Argument ('-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File "' + $supervisor + '"')
  $trigger = New-ScheduledTaskTrigger -AtLogOn -User $user
  $principal = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Highest
  $settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -DontStopOnIdleEnd `
    -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew `
    -RestartCount 999 -RestartInterval (New-TimeSpan -Minutes 1)
  Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger `
    -Principal $principal -Settings $settings -Force | Out-Null

  $retired = @()
  Get-CimInstance Win32_Process | Where-Object {
    ($_.Name -eq 'node.exe' -and $_.CommandLine -like '*nova-powers-mcp.mjs*') -or
    ($_.Name -eq 'powershell.exe' -and $_.CommandLine -like '*nova-local-runtime-keepalive.ps1*' -and $_.CommandLine -notlike '*-Elevated*') -or
    ($_.Name -eq 'node.exe' -and $_.CommandLine -like '*nova-sister-worker.mjs*')
  } | ForEach-Object {
    $retired += "$($_.ProcessId):$($_.Name)"
    Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue
  }
  Start-Sleep -Seconds 3

  Start-ScheduledTask -TaskName $taskName
  Start-Sleep -Seconds 12

  $statusPath = Join-Path $store 'nova-elevated-status.json'
  $status = if (Test-Path $statusPath) { Get-Content $statusPath -Raw } else { '{}' }
  $task = Get-ScheduledTask -TaskName $taskName
  $report = [ordered]@{
    ok = ($task.State -eq 'Running')
    at = (Get-Date).ToString('o')
    taskState = [string]$task.State
    runLevel = [string]$task.Principal.RunLevel
    retired = $retired
    status = $status
  } | ConvertTo-Json -Depth 5
  Set-Content -LiteralPath $done -Value $report -Encoding UTF8
}
catch {
  Set-Content -LiteralPath $done -Value (@{ ok = $false; at = (Get-Date).ToString('o'); error = $_.Exception.Message } | ConvertTo-Json) -Encoding UTF8
  throw
}
