param(
  [switch]$Elevated,
  [string]$ModelUrl = 'http://127.0.0.1:17664/v1',
  [string]$NodeExe = 'C:\Program Files\nodejs\node.exe',
  [string]$Worker = 'C:\Users\Watson\NovaCLI\nova-sister-worker.mjs',
  [string]$LlamaExe = 'C:\Users\Watson\NovaCLI\local-runtime\llama-server.exe',
  [string]$LlamaModel = 'C:\Users\Watson\NovaCLI\local-models\qwen3.5-2b-gguf--Qwen3.5-2B-Q4_K_M.gguf'
)

$ErrorActionPreference = 'SilentlyContinue'

# 2026-12-09: the elevated runtime (scheduled task "Nova Elevated Runtime")
# owns the worker after elevation. A user-level start stays a no-op while
# that marker exists; the elevated supervisor passes -Elevated.
if ((Test-Path (Join-Path $env:USERPROFILE '.nova-cli\nova-elevated-runtime.on')) -and -not $Elevated) { return }

function Test-Model {
  param([string]$Base)
  try {
    $r = Invoke-RestMethod -Uri "$Base/models" -TimeoutSec 3
    return [bool]$r.data
  } catch {
    return $false
  }
}

function Ensure-LocalModel {
  if (Test-Model -Base $ModelUrl) { return }
  if (-not (Test-Path $LlamaExe) -or -not (Test-Path $LlamaModel)) { return }

  $running = @(Get-CimInstance Win32_Process | Where-Object {
    $_.Name -eq 'llama-server.exe' -and $_.CommandLine -like '*17664*'
  })
  if ($running.Count -eq 0) {
    Start-Process -FilePath $LlamaExe -ArgumentList @(
      '-m', "`"$LlamaModel`"",
      '--host', '127.0.0.1',
      '--port', '17664',
      '-c', '4096',
      '-ngl', '0'
    ) -WindowStyle Hidden | Out-Null
    Start-Sleep -Seconds 12
  }
}

while ($true) {
  Ensure-LocalModel

  $env:NOVA_LOCAL_MODEL_URL = $ModelUrl
  $procs = @(Get-CimInstance Win32_Process | Where-Object {
    $_.Name -eq 'node.exe' -and $_.CommandLine -like '*nova-sister-worker.mjs*'
  })

  if ($procs.Count -eq 0) {
    Start-Process -FilePath $NodeExe -ArgumentList "`"$Worker`"" -WindowStyle Hidden |
      Out-Null
  }

  Start-Sleep -Seconds 15
}
