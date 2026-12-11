# Uso: powershell -File grupos-no-painel.ps1 [-Out pasta] [-W largura -H altura]. Tudo oculto, demo sem backend.
param([string]$Out = "$PSScriptRoot\..\shots-grupos", [string]$Script = "grupos-no-painel.txt", [string]$Window = "")
$exe = "$PSScriptRoot\..\build\briks_cui.exe"
New-Item -ItemType Directory -Force $Out | Out-Null
$env:BRIKS_DEMO = "msgs"; $env:BRIKS_DOCK = "default"; $env:BRIKS_SCRIPT = "$PSScriptRoot\$Script"; $env:BRIKS_SCRIPT_OUT = $Out
$env:BRIKS_SCRIPT_SHOTS = "1"; $env:BRIKS_NET_LOOPBACK_ONLY = "1"; $env:BRIKS_HIDDEN = "1"
if ($Window) { $env:BRIKS_WINDOW = $Window } else { Remove-Item Env:BRIKS_WINDOW -ErrorAction SilentlyContinue }
$env:BRIKS_LAYOUT_FILE = Join-Path $env:TEMP "briks-grupos-layout.json"; Remove-Item $env:BRIKS_LAYOUT_FILE -ErrorAction SilentlyContinue
$p = Start-Process -FilePath $exe -PassThru
if (-not $p.WaitForExit(90000)) { $p.Kill(); Write-Host "TEMPO ESGOTADO" }
Write-Host "saida: $($p.ExitCode)"
