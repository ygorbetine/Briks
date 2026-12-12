# Uso: powershell -File divisorias.ps1 [-Out pasta]. Prova que, ao arrastar UMA divisória, só ela se move (as outras ficam em px, tol. 1) nos layouts
# padrão do demo, em linha com 4 painéis e aninhado (os dois últimos sem 'm' = layout salvo antigo). Sai com código != 0 se algum expect falhar.
param([string]$Out = "$PSScriptRoot\..\shots-divisorias")
$exe = "$PSScriptRoot\..\build\briks_cui.exe"; $falhas = 0
function Rodar($roteiro, $pasta, $layout) {
    New-Item -ItemType Directory -Force $pasta | Out-Null
    $env:BRIKS_DEMO = "msgs"; $env:BRIKS_SCRIPT = "$PSScriptRoot\divisorias\$roteiro.txt"; $env:BRIKS_SCRIPT_OUT = $pasta
    $env:BRIKS_SCRIPT_SHOTS = "1"; $env:BRIKS_NET_LOOPBACK_ONLY = "1"; $env:BRIKS_HIDDEN = "1"; Remove-Item Env:BRIKS_WINDOW -ErrorAction SilentlyContinue
    $env:BRIKS_LAYOUT_FILE = Join-Path $env:TEMP "briks-divisorias-layout.json"; Remove-Item $env:BRIKS_LAYOUT_FILE -ErrorAction SilentlyContinue
    if ($layout) { Remove-Item Env:BRIKS_DOCK -ErrorAction SilentlyContinue; Set-Content $env:BRIKS_LAYOUT_FILE $layout -NoNewline } else { $env:BRIKS_DOCK = "default" }
    $p = Start-Process -FilePath $exe -PassThru -NoNewWindow -RedirectStandardError "$pasta\err.txt"
    $null = $p.Handle
    if (-not $p.WaitForExit(120000)) { $p.Kill(); Write-Host "TEMPO ESGOTADO" }
    Get-Content "$pasta\err.txt" | Select-String "roteiro: FALHOU"
    Write-Host "$roteiro : saida $($p.ExitCode)"; if ($p.ExitCode -ne 0) { $script:falhas++ }
}
Rodar "trio" "$Out\trio" $null
Rodar "linear4" "$Out\linear4" '{"v":0,"r":0.2,"a":{"p":"servers"},"b":{"v":0,"r":0.35,"a":{"p":"nav"},"b":{"v":0,"r":0.7,"a":{"p":"chat"},"b":{"p":"friends"}}}}'
Rodar "aninhado" "$Out\aninhado" '{"v":0,"r":0.25,"a":{"v":1,"r":0.5,"a":{"p":"nav"},"b":{"v":0,"r":0.5,"a":{"p":"members"},"b":{"p":"voice"}}},"b":{"v":1,"r":0.6,"a":{"v":0,"r":0.7,"a":{"p":"chat"},"b":{"p":"friends"}},"b":{"p":"history"}}}'
exit $falhas
