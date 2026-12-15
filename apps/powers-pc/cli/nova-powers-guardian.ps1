$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$main = Join-Path $root 'nova-powers.mjs'
$backupRoot = Join-Path $env:USERPROFILE '.nova-cli\self-heal'
$logPath = Join-Path $backupRoot 'guardian.log'
$files = @('nova-powers.mjs','nova-powers-ui\fancy-server.mjs','nova-grandmaster.mjs','nova-tools.mjs','nova-search-results.mjs','nova-self-heal.mjs','nova-logo-art.mjs')
New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
function Write-GuardianLog([string]$text) { Add-Content -LiteralPath $logPath -Value "$(Get-Date -Format o) $text" }
function Test-Module([string]$path) { & node --check $path 2>$null; return ($LASTEXITCODE -eq 0) }
foreach ($name in $files) {
  $target = Join-Path $root $name
  if ((Test-Path -LiteralPath $target -PathType Leaf) -and -not (Test-Module $target)) {
    Write-GuardianLog "Syntax failure in $name; looking for a verified recovery copy."
    $dirs = Get-ChildItem -LiteralPath $backupRoot -Directory -Filter "$name-*" -ErrorAction SilentlyContinue | Sort-Object Name -Descending
    $restored = $false
    foreach ($dir in $dirs) {
      $candidate = Join-Path $dir.FullName $name
      $pin = Join-Path $dir.FullName 'source.sha256'
      if (!(Test-Path $candidate) -or !(Test-Path $pin)) { continue }
      $expected = (Get-Content -LiteralPath $pin -Raw).Trim()
      $actual = (Get-FileHash -LiteralPath $candidate -Algorithm SHA256).Hash.ToLowerInvariant()
      if ($expected -ne $actual -or !(Test-Module $candidate)) { continue }
      Copy-Item -LiteralPath $candidate -Destination $target -Force
      $restored = $true
      Write-GuardianLog "Restored $name from $($dir.Name)."
      break
    }
    if (!$restored) { Write-GuardianLog "No valid recovery copy for $name; launch stopped."; exit 2 }
  }
}
$attempt = 0
while ($true) {
  Push-Location $root
  try { & node $main @args; $code = $LASTEXITCODE }
  finally { Pop-Location }
  if ($code -eq 0) { exit 0 }
  $attempt++
  Write-GuardianLog "Nova-Powers exited with code $code (restart $attempt)."
  if ($attempt -ge 3) { Write-GuardianLog 'Restart limit reached; stopping to avoid a crash loop.'; exit $code }
  Start-Sleep -Seconds 2
}
