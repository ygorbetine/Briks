# Compila para Linux (compilação cruzada com zig; nada é executado) a camada src/plat/plat_posix.c, core.c, backend.c, storage.c e os testes puros.
# Em Linux de verdade basta: cmake -S apps/desktop-cui -B build && cmake --build build && ctest --test-dir build
# Uso: .\scripts\linux-ui-check.ps1 [-Zig C:\caminho\zig.exe]
param([string]$Zig = (Get-Command zig -ErrorAction SilentlyContinue).Source)
$ErrorActionPreference = 'Stop'
if (-not $Zig) { throw 'zig.exe não encontrado (passe -Zig C:\caminho\zig.exe)' }
$root = Join-Path $PSScriptRoot '..'
$out = Join-Path $env:TEMP 'briks-ui-linux'; New-Item -ItemType Directory -Force $out | Out-Null
$flags = @('cc', '-target', 'x86_64-linux-gnu.2.31', '-Wall', '-Wextra', '-Wno-unused-parameter', '-I', (Join-Path $root 'src'))
$fail = 0
function Build($name, $srcs, [switch]$ObjOnly) {
  $a = $flags + $(if ($ObjOnly) { '-c' }) + @('-o', (Join-Path $out $name)) + ($srcs | % { Join-Path $root $_ }) + '-lpthread'
  & $Zig @a; if ($LASTEXITCODE -ne 0) { Write-Host "FALHOU: $name" -ForegroundColor Red; $script:fail++ } else { Write-Host "ok: $name" }
}
foreach ($f in 'core', 'backend', 'storage') { Build "$f.o" @("src/$f.c") -ObjOnly }
Build 'plat_posix.o' @('src/plat/plat_posix.c') -ObjOnly
Build 'plat_test' @('tests/plat_test.c', 'src/plat/plat_posix.c')
Build 'richtext_test' @('tests/richtext_test.c', 'src/richtext.c')
Build 'sons_test' @('tests/sons_test.c', 'src/sons_util.c')
Build 'call_test' @('tests/call_test.c', 'src/callhist.c', 'src/json.c')
Build 'nudge_test' @('tests/nudge_test.c')
Build 'ppres_test' @('tests/ppres_test.c')
exit $fail
