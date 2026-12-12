# Uso: powershell -File grupos-divisoria.ps1 [-Out pasta]. Roda os dois roteiros de arraste da divisória Menu|Conversa (layout padrão e layout aninhado com grupos manual).
param([string]$Out = "$PSScriptRoot\..\shots-divisoria")
$exe = "$PSScriptRoot\..\build\briks_cui.exe"
function Rodar($roteiro, $pasta, $layout) {
    New-Item -ItemType Directory -Force $pasta | Out-Null
    $env:BRIKS_DEMO = "msgs"; $env:BRIKS_SCRIPT = "$PSScriptRoot\$roteiro"; $env:BRIKS_SCRIPT_OUT = $pasta
    $env:BRIKS_SCRIPT_SHOTS = "1"; $env:BRIKS_NET_LOOPBACK_ONLY = "1"; $env:BRIKS_HIDDEN = "1"; Remove-Item Env:BRIKS_WINDOW -ErrorAction SilentlyContinue
    $env:BRIKS_LAYOUT_FILE = Join-Path $env:TEMP "briks-divisoria-layout.json"; Remove-Item $env:BRIKS_LAYOUT_FILE -ErrorAction SilentlyContinue
    if ($layout) { Remove-Item Env:BRIKS_DOCK -ErrorAction SilentlyContinue; Set-Content $env:BRIKS_LAYOUT_FILE $layout -NoNewline } else { $env:BRIKS_DOCK = "default" }
    $p = Start-Process -FilePath $exe -PassThru -NoNewWindow -RedirectStandardError "$pasta\err.txt"
    if (-not $p.WaitForExit(90000)) { $p.Kill(); Write-Host "TEMPO ESGOTADO" }
    Get-Content "$pasta\err.txt" | Select-String "roteiro"
    Write-Host "$roteiro saida: $($p.ExitCode)"
}
Rodar "grupos-divisoria.txt" "$Out\padrao" $null
Rodar "grupos-divisoria-aninhada.txt" "$Out\aninhado" '{"v":0,"r":0.5,"a":{"v":0,"r":0.2,"m":1,"a":{"p":"servers"},"b":{"p":"nav"}},"b":{"p":"chat"}}'
