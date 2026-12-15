param(
  [string]$RepoPath = (Resolve-Path (Join-Path $PSScriptRoot "..\..")),
  [int]$Port = 4173,
  [switch]$NoTunnel
)
$ErrorActionPreference = "Stop"
function Need($cmd) { -not (Get-Command $cmd -ErrorAction SilentlyContinue) }

Write-Host "=== INSTA Mission Control bootstrap ===" -ForegroundColor Cyan
if (Need node) {
  if (Need winget) { throw "Node.js 20+ not found and winget is unavailable." }
  winget install OpenJS.NodeJS.LTS -e --accept-package-agreements --accept-source-agreements
  $env:Path = "C:\Program Files\nodejs;$env:Path"
}
$nodeMajor = [int]((node -p "process.versions.node.split('.')[0]").Trim())
if ($nodeMajor -lt 20) { throw "Node.js 20+ required. Current: $(node -v)" }

if (Need gh) {
  if (Need winget) { throw "GitHub CLI not found and winget is unavailable." }
  winget install GitHub.cli -e --accept-package-agreements --accept-source-agreements
  $env:Path = "C:\Program Files\GitHub CLI;$env:Path"
}
gh auth status *> $null
if ($LASTEXITCODE -ne 0) {
  Write-Host "GitHub login is required once. A browser window may open." -ForegroundColor Yellow
  gh auth login --web --git-protocol https
  if ($LASTEXITCODE -ne 0) { throw "GitHub authentication was not completed." }
}

if (Need agenthud) {
  Write-Host "Installing AgentHUD..." -ForegroundColor DarkCyan
  npm i -g agenthud
  $env:Path = "$env:APPDATA\npm;$env:Path"
}

if (-not $NoTunnel -and (Need cloudflared)) {
  if (Need winget) { throw "cloudflared not found and winget is unavailable." }
  winget install Cloudflare.cloudflared -e --accept-package-agreements --accept-source-agreements
  $env:Path = "$env:LOCALAPPDATA\Microsoft\WinGet\Links;$env:Path"
}

$mc = Join-Path $RepoPath "mission-control"
if (-not (Test-Path (Join-Path $mc "server.mjs"))) { throw "mission-control/server.mjs not found under $RepoPath" }
$tokenBytes = [System.Security.Cryptography.RandomNumberGenerator]::GetBytes(24)
$token = [Convert]::ToHexString($tokenBytes).ToLowerInvariant()
$env:MISSION_CONTROL_TOKEN = $token
$env:PORT = "$Port"
$env:INSTA_REPO = "loftfull/INSTA"
$env:INSTA_BRANCH = "codex/phase-1-foundation"

Write-Host "Starting dashboard server..." -ForegroundColor DarkCyan
$server = Start-Process powershell -PassThru -WindowStyle Minimized -ArgumentList @(
  "-NoExit","-Command",
  "cd '$mc'; `$env:MISSION_CONTROL_TOKEN='$token'; `$env:PORT='$Port'; `$env:INSTA_REPO='loftfull/INSTA'; `$env:INSTA_BRANCH='codex/phase-1-foundation'; node server.mjs"
)
Start-Sleep -Seconds 2

Write-Host "Starting AgentHUD in a separate terminal..." -ForegroundColor DarkCyan
Start-Process powershell -ArgumentList @("-NoExit","-Command","cd '$RepoPath'; agenthud --cwd") | Out-Null

$local = "http://127.0.0.1:$Port/?token=$token"
Write-Host "Local dashboard: $local" -ForegroundColor Green
if ($NoTunnel) { Start-Process $local; exit 0 }

$stdoutLog = Join-Path $env:TEMP "insta-cloudflared-$PID.out.log"
$stderrLog = Join-Path $env:TEMP "insta-cloudflared-$PID.err.log"
Write-Host "Starting temporary HTTPS tunnel..." -ForegroundColor DarkCyan
$tunnel = Start-Process cloudflared -PassThru -WindowStyle Hidden -RedirectStandardOutput $stdoutLog -RedirectStandardError $stderrLog -ArgumentList @("tunnel","--url","http://127.0.0.1:$Port","--no-autoupdate")
$url = $null
for ($i=0; $i -lt 40; $i++) {
  Start-Sleep -Milliseconds 500
  $text = ""
  if (Test-Path $stdoutLog) { $text += Get-Content $stdoutLog -Raw -ErrorAction SilentlyContinue }
  if (Test-Path $stderrLog) { $text += "`n" + (Get-Content $stderrLog -Raw -ErrorAction SilentlyContinue) }
  $m = [regex]::Match($text, 'https://[a-z0-9-]+\.trycloudflare\.com')
  if ($m.Success) { $url = $m.Value; break }
}
if ($url) {
  $remote = "$url/?token=$token"
  Write-Host "REMOTE MISSION CONTROL:" -ForegroundColor Cyan
  Write-Host $remote -ForegroundColor Green
  Set-Clipboard $remote
  Write-Host "URL copied to clipboard. Keep this PowerShell/server running while remote access is needed." -ForegroundColor Yellow
  Start-Process $remote
} else {
  Write-Warning "Tunnel URL was not detected. Local dashboard is working at $local. See $stdoutLog and $stderrLog"
  Start-Process $local
}
