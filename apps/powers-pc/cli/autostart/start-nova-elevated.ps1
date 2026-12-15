# Nova elevated runtime supervisor (2026-12-09)
# Runs from the scheduled task "Nova Elevated Runtime" at logon with
# highest privileges. Owns ONLY the tool-executing side:
#   - Nova-Powers MCP server on 127.0.0.1:17658 (what her phone calls)
#   - the sister runtime keepalive (worker + local model), marked -Elevated
# It never starts or stops the NOVA1 stream/pairing listener.
param()

$ErrorActionPreference = 'SilentlyContinue'
$store = Join-Path $env:USERPROFILE '.nova-cli'
$logDir = Join-Path $store 'logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$marker = Join-Path $store 'nova-elevated-runtime.on'
$statusFile = Join-Path $store 'nova-elevated-status.json'

$NodeExe = 'C:\Program Files\nodejs\node.exe'
$McpScript = 'C:\Users\Watson\NovaCLI\nova-terminal\nova-powers-mcp.mjs'
$McpDir = 'C:\Users\Watson\NovaCLI\nova-terminal'
$Keepalive = 'C:\Users\Watson\NovaCLI\nova-local-runtime-keepalive.ps1'
$PsExe = 'C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe'

function Test-PortFree($p) {
  -not (Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue)
}

function Get-Elevated {
  try {
    $id = [Security.Principal.WindowsIdentity]::GetCurrent()
    $pr = New-Object Security.Principal.WindowsPrincipal($id)
    return $pr.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
  } catch { return $false }
}

function Write-Status($state) {
  $mcp = -not (Test-PortFree 17658)
  $worker = @(Get-CimInstance Win32_Process | Where-Object {
    $_.Name -eq 'node.exe' -and $_.CommandLine -like '*nova-sister-worker.mjs*'
  }).Count -gt 0
  $obj = [ordered]@{
    supervisorPid = $PID
    elevated      = (Get-Elevated)
    state         = $state
    mcpListening  = $mcp
    workerRunning = $worker
    at            = (Get-Date).ToString('o')
  }
  $obj | ConvertTo-Json | Set-Content -LiteralPath $statusFile -Encoding UTF8
}

Set-Content -LiteralPath $marker -Value ("elevated runtime owned by scheduled task; supervisor pid $PID; started " + (Get-Date).ToString('o')) -Encoding UTF8

while ($true) {
  if (Test-PortFree 17658) {
    Start-Process -FilePath $NodeExe `
      -ArgumentList "`"$McpScript`" start" `
      -WorkingDirectory $McpDir -WindowStyle Hidden `
      -RedirectStandardOutput (Join-Path $logDir 'nova-powers-mcp-admin.out.log') `
      -RedirectStandardError (Join-Path $logDir 'nova-powers-mcp-admin.err.log') | Out-Null
  }

  $ka = @(Get-CimInstance Win32_Process | Where-Object {
    $_.Name -eq 'powershell.exe' -and
    $_.CommandLine -like '*nova-local-runtime-keepalive.ps1*' -and
    $_.CommandLine -like '*-Elevated*'
  })
  if ($ka.Count -eq 0) {
    Start-Process -FilePath $PsExe `
      -ArgumentList @('-NoProfile', '-WindowStyle', 'Hidden', '-ExecutionPolicy', 'Bypass', '-File', "`"$Keepalive`"", '-Elevated') `
      -WindowStyle Hidden | Out-Null
  }

  Write-Status 'running'
  Start-Sleep -Seconds 60
}
