# Valida que o briks-core compila para Linux a partir do Windows (cargo check, sem linkar nem rodar nada).
# PrÃ©-requisitos (fora do repositÃ³rio): zig no PATH como zig.exe, rust target x86_64-unknown-linux-gnu, cmake do Visual Studio.
# Uso: .\scripts\linux-check.ps1 [-Tests]
param([switch]$Tests, [string]$Zig = (Get-Command zig -ErrorAction SilentlyContinue).Source)
$ErrorActionPreference = 'Stop'
if (-not $Zig) { throw 'zig.exe nÃ£o encontrado (passe -Zig C:\caminho\zig.exe)' }
$wrap = Join-Path $env:TEMP 'briks-zig-wrap'
New-Item -ItemType Directory -Force $wrap | Out-Null
$zigFwd = $Zig -replace '\\','/'
# cc-rs passa --target=x86_64-unknown-linux-gnu, que o zig nÃ£o entende: o wrapper descarta e fixa o alvo (glibc 2.31).
@"
const {spawnSync}=require('child_process');
const a=process.argv.slice(2).filter(x=>!x.startsWith('--target=')&&!x.startsWith('-fuse-ld'));
const r=spawnSync('$zigFwd',[process.env.ZIG_MODE||'cc','-target','x86_64-linux-gnu.2.31',...a],{stdio:'inherit'});
process.exit(r.status===null?1:r.status);
"@ | Set-Content "$wrap\zcc.js" -Encoding ascii
'@node "%~dp0zcc.js" %*' | Set-Content "$wrap\zcc.cmd" -Encoding ascii
'@set ZIG_MODE=c++' + "`r`n" + '@node "%~dp0zcc.js" %*' | Set-Content "$wrap\zxx.cmd" -Encoding ascii
"@`"$Zig`" ar %*" | Set-Content "$wrap\zar.cmd" -Encoding ascii
# pkg-config falso: sÃ³ para o alsa-sys passar no check (nÃ£o liga nada)
"const a=process.argv.slice(2);if(a.includes('--version'))console.log('0.29.2');else if(a.includes('--modversion'))console.log('1.2.11');else if(a.includes('--libs'))console.log('-lasound');else if(a.includes('--cflags'))console.log('');" | Set-Content "$wrap\pkgcfg.js" -Encoding ascii
'@node "%~dp0pkgcfg.js" %*' | Set-Content "$wrap\pkgcfg.cmd" -Encoding ascii
New-Item -ItemType Directory -Force "$wrap\fakeopus" | Out-Null
$env:LIBOPUS_LIB_DIR = "$wrap\fakeopus"; $env:LIBOPUS_STATIC = '1'
$env:PKG_CONFIG = "$wrap\pkgcfg.cmd"; $env:PKG_CONFIG_ALLOW_CROSS = '1'
$env:CC_x86_64_unknown_linux_gnu = "$wrap\zcc.cmd"; $env:CXX_x86_64_unknown_linux_gnu = "$wrap\zxx.cmd"; $env:AR_x86_64_unknown_linux_gnu = "$wrap\zar.cmd"
$env:CARGO_TARGET_X86_64_UNKNOWN_LINUX_GNU_LINKER = "$wrap\zcc.cmd"
$env:CARGO_TARGET_DIR = Join-Path $env:TEMP 'briks-target-linux'
Push-Location (Join-Path $PSScriptRoot '..\briks-core')
try {
  $a = @('check', '--target', 'x86_64-unknown-linux-gnu', '--message-format', 'short'); if ($Tests) { $a += '--tests' }
  $ErrorActionPreference = 'Continue'
  & cargo @a
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally { Pop-Location }

