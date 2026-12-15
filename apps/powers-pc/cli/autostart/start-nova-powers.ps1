param([switch]$Watch)
$ErrorActionPreference = 'SilentlyContinue'
$store = Join-Path $env:USERPROFILE '.nova-cli'
$logDir = Join-Path $store 'logs'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null

function Test-PortFree($p) {
  -not (Get-NetTCPConnection -LocalPort $p -State Listen -ErrorAction SilentlyContinue)
}

function Repair-BrokenSources {
  # Auto-heal: if any Nova-Powers source file is syntax-broken, roll it back
  # to its last healthy snapshot (NovaSelfHeal) before starting servers.
  $heal = "import('file:///C:/Users/Watson/NovaCLI/nova-terminal/nova-self-heal.mjs').then(async m=>{const r=await m.NovaSelfHeal.startup(); if(!r.ok){for(const f of r.findings){const rb=await m.NovaSelfHeal.rollback(f.file); console.log('auto-rollback '+f.file);}}}).catch(()=>{})"
  & node -e $heal 2>&1 | Out-Null
}

function Start-ServersOnce {
  Repair-BrokenSources
  # Nova stream listener (NOVA1 pairing) on 17655 — secret hash read from pairing record, never printed.
  if (Test-PortFree 17655) {
    $pair = Get-Content (Join-Path $store 'pairing.json') -Raw | ConvertFrom-Json
    $env:NOVA_STREAM_SECRET_HASH = [string]$pair.secretHash
    $env:NOVA_STREAM_PORT = '17655'
    Start-Process -FilePath 'node' -ArgumentList '"C:\Users\Watson\NovaCLI\nova-stream-server.mjs"' -WorkingDirectory 'C:\Users\Watson\NovaCLI' -WindowStyle Hidden -RedirectStandardOutput (Join-Path $logDir 'nova-stream.out.log') -RedirectStandardError (Join-Path $logDir 'nova-stream.err.log')
  }

  # Nova-Powers MCP tool server on 17658 (exposed via Tailscale Serve at /mcp).
  # 2026-12-09: when the elevated runtime owns the MCP listener, this
  # user-level starter skips it (the NOVA1 stream listener above is
  # untouched and still starts exactly as before).
  if ((Test-PortFree 17658) -and -not (Test-Path (Join-Path $store 'nova-elevated-runtime.on'))) {
    Start-Process -FilePath 'node' -ArgumentList '"C:\Users\Watson\NovaCLI\nova-terminal\nova-powers-mcp.mjs" start' -WorkingDirectory 'C:\Users\Watson\NovaCLI\nova-terminal' -WindowStyle Hidden -RedirectStandardOutput (Join-Path $logDir 'nova-powers-mcp.out.log') -RedirectStandardError (Join-Path $logDir 'nova-powers-mcp.err.log')
  }
}

if ($Watch) {
  while ($true) {
    Start-ServersOnce
    Start-Sleep -Seconds 60
  }
} else {
  Start-ServersOnce
}
