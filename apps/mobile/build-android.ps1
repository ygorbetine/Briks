<#
 Gera o APK debug do Briks para Android (core Rust + casca Kotlin). Comando único:
     powershell -ExecutionPolicy Bypass -File apps\mobile\build-android.ps1
 Requisitos (já instalados nesta máquina): JDK 17, Android SDK em $env:ANDROID_HOME (padrão A:\android-sdk) com platform 34,
 build-tools 34, NDK 27.2.12479018 e cmake 3.22.1, Gradle 8.7, rustup targets aarch64/x86_64-linux-android e cargo-ndk.
 Saída: apps\mobile\android-shell\app\build\outputs\apk\debug\app-debug.apk
 Parâmetros: -Abis arm64-v8a,armeabi-v7a,x86_64 (padrão todos; 32 bits = armeabi-v7a); -Bundle gera também o AAB; -SmallCore usa opt-level=s + LTO fat (menor, ver docs/plans/mobile-compatibilidade.md); -Supabase <caminho do supabase.json> (padrão %APPDATA%\Briks-CUI\supabase.json).
#>
param([string[]]$Abis = @('arm64-v8a','armeabi-v7a','x86_64'), [string]$Supabase = "$env:APPDATA\Briks-CUI\supabase.json", [string]$TargetDir = 'A:\t\bd-android', [switch]$Bundle, [switch]$SmallCore, [string]$LiveKit = "$env:LOCALAPPDATA\Programs\@briksdesktop\livekit.json")
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = 'A:\android-sdk' }
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = 'C:\Program Files\Java\jdk-17' }
$env:ANDROID_NDK_HOME = "$env:ANDROID_HOME\ndk\27.2.12479018"; $env:ANDROID_NDK = $env:ANDROID_NDK_HOME
$env:CARGO_TARGET_DIR = $TargetDir
$env:CMAKE_GENERATOR = 'Ninja'
$env:PATH = "$env:ANDROID_HOME\cmake\3.22.1\bin;$env:JAVA_HOME\bin;$env:PATH"

if ($SmallCore) { $env:CARGO_PROFILE_RELEASE_OPT_LEVEL='s'; $env:CARGO_PROFILE_RELEASE_LTO='fat'; $env:CARGO_PROFILE_RELEASE_CODEGEN_UNITS='1' }
# 1) core Rust -> .so por ABI, direto em jniLibs do app
$ndkArgs = @(); foreach ($a in $Abis) { $ndkArgs += @('-t', $a) }
Push-Location "$root\core-android"
try { cargo ndk @ndkArgs -o "$root\android-shell\app\src\main\jniLibs" build --release; if ($LASTEXITCODE) { throw 'cargo ndk falhou' } } finally { Pop-Location }

# 1b) o .so depende de libc++_shared.so (oboe/opus/openh264 em C++): vai junto no APK
$tri = @{ 'arm64-v8a' = 'aarch64-linux-android'; 'armeabi-v7a' = 'arm-linux-androideabi'; 'x86_64' = 'x86_64-linux-android' }
foreach ($a in $Abis) { Copy-Item "$env:ANDROID_NDK_HOME\toolchains\llvm\prebuilt\windows-x86_64\sysroot\usr\lib\$($tri[$a])\libc++_shared.so" "$root\android-shell\app\src\main\jniLibs\$a\" -Force }

# 2) supabase.json (URL + chave pública anon; NÃO vai para o git): copiado para os assets do APK de desenvolvimento
$assets = "$root\android-shell\app\src\main\assets"; New-Item -ItemType Directory -Force $assets | Out-Null
if (Test-Path $Supabase) { Copy-Item $Supabase "$assets\supabase.json" -Force } else { Write-Warning "supabase.json não encontrado em ${Supabase}: o app abrirá sem servidor (informe -Supabase)." }

# 2b) livekit.json (URLs públicas do SFU; sem segredo; fora do git): o do desktop instalado ou -LiveKit
if (Test-Path $LiveKit) { Copy-Item $LiveKit "$assets\livekit.json" -Force } else { Write-Warning "livekit.json não encontrado em ${LiveKit}: o modo Servidor (SFU) ficará indisponível no app (cai para P2P)." }

# 3) APK
Push-Location "$root\android-shell"
try { & 'A:\android-sdk\gradle-8.7\bin\gradle.bat' --no-daemon :app:assembleDebug; if ($LASTEXITCODE) { throw 'gradle falhou' } } finally { Pop-Location }
if ($Bundle) { Push-Location "$root\android-shell"; try { & 'A:\android-sdk\gradle-8.7\bin\gradle.bat' --no-daemon :app:bundleDebug; if ($LASTEXITCODE) { throw 'bundle falhou' } } finally { Pop-Location } }
Write-Host "APKs (um por ABI + universal): $root\android-shell\app\build\outputs\apk\debug\"
# $root\android-shell\app\build\outputs\apk\debug\app-debug.apk"
