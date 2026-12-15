# briks-core no Android — o que foi feito, como gerar o APK e o que falta

Branch `mobile-core-android` (base `briks-dev` a490046). Nada publicado, nada enviado ao remoto.

## Resultado
- **O `briks-core` compila para Android** (`aarch64-linux-android` e `x86_64-linux-android`), incluindo WebRTC (webrtc-rs), SFU/LiveKit, SQLite, Opus, TLS (rustls+ring), RNNoise, openh264 e cpal (Oboe).
- Há um **APK debug instalável** com o core embutido e um app mínimo em Kotlin: login (e-mail/senha), lista de amigos, chat direto (DM) e sala de voz.
- **Não foi possível rodar o APK aqui**: o PC tem a virtualização desligada no firmware (`VirtualizationFirmwareEnabled = False`), então o emulador x86_64 não sobe, e não há aparelho USB. O que foi verificado: o APK é válido (`aapt2 dump badging`), traz `libbriks_core.so` + `libc++_shared.so` para `arm64-v8a` e `x86_64`, e as três funções JNI estão exportadas (`nm -D`). **O primeiro teste real precisa ser num celular** (`adb install`, abaixo).

## Gerar o APK (comando único)
```powershell
powershell -ExecutionPolicy Bypass -File apps\mobile\build-android.ps1
```
Saída: `apps\mobile\android-shell\app\build\outputs\apk\debug\app-debug.apk` (~21 MB). Instalar num celular com depuração USB:
```powershell
A:\android-sdk\platform-tools\adb.exe install -r apps\mobile\android-shell\app\build\outputs\apk\debug\app-debug.apk
```
O script: (1) `cargo ndk` compila o core para os dois ABIs direto em `jniLibs`; (2) copia o `libc++_shared.so` do NDK; (3) copia o `supabase.json` (URL + chave pública anon, padrão `%APPDATA%\Briks-CUI\supabase.json`, **fora do git**, ver `.gitignore`) para os assets; (4) `gradle :app:assembleDebug`. Parâmetros: `-Abis arm64-v8a` (só celular, mais rápido), `-Supabase <arquivo>`, `-TargetDir <pasta do cargo>`.

Ferramentas instaladas (todas fora do repo, em `A:\android-sdk`, compartilhado com a sessão "Briks Mobile"): cmdline-tools, platform-tools, platform 34, build-tools 34.0.0, **NDK 27.2.12479018 (r27c)**, cmake 3.22.1 (+ninja), Gradle 8.7, imagem de emulador x86_64 API 34; JDK 17 já existia em `C:\Program Files\Java\jdk-17`. Rust: `rustup target add aarch64-linux-android x86_64-linux-android` e `cargo install cargo-ndk`. Alvo do cargo: `A:\t\bd-android`.

## Estrutura
| Pasta | O que é |
|---|---|
| `apps/mobile/core-android/` | crate `briks-core-android` (cdylib `libbriks_core.so`). Inclui, por `#[path]`, **os mesmos módulos** de `apps/desktop-cui/briks-core/src` (lista em `src/mods.rs`) — uma só fonte de verdade, sem duplicar código. Expõe JNI em `src/lib.rs`. Tem o próprio `Cargo.toml`/`Cargo.lock` (cópia do lock do core) para não mexer no build do Windows. |
| `apps/mobile/android-shell/` | projeto Gradle (Kotlin, sem AndroidX, UI em código). `Core.kt` = JNI + cliente do IPC; `MainActivity.kt` = telas. |
| `apps/mobile/build-android.ps1` | build completo. |

## Como o core é usado (FFI)
- No desktop o core **não** tem C ABI: a CUI o abre como processo filho e conversa por **TCP 127.0.0.1 + uma linha JSON por mensagem** (`ipc.rs`; `hello` com token, depois `{"cmd":...}` / `{"ev":...}`).
- No Android o core roda **dentro do processo do app**: `Core.nativeStart(dataDir, token, url, key)` sobe um runtime tokio numa thread, faz `ipc::bind()` + `ipc::serve()` e devolve a porta; o Kotlin abre o socket local e fala o **mesmo protocolo** (nada da API foi reescrito). Funções JNI: `nativeInit(Context)` (entrega JavaVM/Context ao `ndk-context`, exigido pelo Oboe), `nativeStart`, `nativeVersion`.
- **UniFFI não compensa agora**: a API é JSON dinâmico com dezenas de comandos/eventos; UniFFI exigiria redesenhá-la como chamadas tipadas. JNI mínimo + IPC JSON local dá a mesma superfície do desktop. Reavaliar se a API virar tipada.
- Comandos usados pelo app: `account.status/login/signup/logout`, `friends.list`, `session.start`, `dm.open/dm.close`, `chat.send` (+ evento `chat.message`), `room.join/room.leave` (sala de voz, modo P2P). Eventos tratados: `account.state/profile/notice`, `friends.list`, `session.ready`, `chat.message`, `dm.state`, `error`.

## O que quebrou e como foi resolvido
| Problema | Solução |
|---|---|
| Faltavam NDK/SDK/cmake | instalados (acima). `audiopus_sys` constrói o Opus com **cmake**: usar `CMAKE_GENERATOR=Ninja` (o gerador padrão tenta o MSBuild do Visual Studio) e `ANDROID_NDK`. |
| `ring`, `libsqlite3-sys`, `oboe-sys`, `audiopus_sys` ("clang não encontrado") | resolvidos pelo `cargo ndk` com o NDK; nenhum precisou de alteração. |
| `capture`, `camera`, `procaudio`, `mfenc`, `gpuconv`, `share`, `main` usavam `windows::`/`windows_capture` sem `cfg` | itens Windows marcados `#[cfg(windows)]`; **stubs `#[cfg(not(windows))]` com a mesma API** (captura de tela/janela, webcam real, áudio por processo e Media Foundation devolvem "indisponível"; `list_sources` vazio; `cpu_ms` 0; `watch_parent` no-op). `gpuconv` só existe no Windows. Teste unitários desses módulos ficam `#[cfg(all(test, windows))]`. |
| `openh264` e `memmap2` estavam só em `[target.'cfg(windows)']` | movidos para `[dependencies]` (são multiplataforma). `openh264` compila do fonte no NDK sem problemas. |
| `-lwinmm` (`#[link]` incondicional em `share.rs`) | `#[cfg(windows)]` + stubs de `timeBeginPeriod/EndPeriod`. |
| `libc++_shared.so` exigido em runtime | o script copia do NDK para `jniLibs`. |

Alterações no código do desktop: apenas `cfg` e movimento de duas dependências; o comportamento no Windows não muda (ver "Verificação no Windows").

## Verificação no Windows
`apps\desktop-cui\scripts\testes-core.ps1` (modo seguro, sem GPU) foi executado com as alterações — resultado registrado no fim deste arquivo.

## O que ainda falta
1. **Testar num aparelho real** (login, lista de amigos, DM, sala de voz). Nada disso foi exercitado em runtime Android ainda; só compila e empacota.
2. **Voz**: cpal usa Oboe; falta confirmar captura/reprodução, permissão `RECORD_AUDIO` em runtime (o app já pede), roteamento (fone/alto-falante/Bluetooth) e **serviço em primeiro plano** (a chamada morre com a tela apagada/app em segundo plano). AEC (`aec.rs`) e RNNoise rodam em Rust puro, mas não foram medidos no celular.
3. **Transmissão/câmera**: captura de tela via **MediaProjection** e câmera via **CameraX** (Kotlin) precisam alimentar o core (hoje os stubs recusam); encode H264 por **MediaCodec** em vez de openh264/Media Foundation; assistir transmissões alheias exige decodificar e desenhar o vídeo (hoje o core escreve quadros em arquivo compartilhado com a UI — `video.rs` `FrameSink`/`mmap`).
4. **Chave local**: no Windows a identidade usa DPAPI (`windows-sys`); verificar `atrest.rs`/`identity.rs` no Android (hoje roda sem proteção do Keystore) — usar Android Keystore para cifrar a chave do arquivo.
5. **UI de verdade**: o app atual é um esqueleto. A UI (escolhida na sessão do plano mobile, `docs/plans/mobile.md`) deve consumir o mesmo protocolo; o `Core.kt` já é reaproveitável.
6. **iOS** é outro tópico: JNI não vale; o mesmo desenho (core embutido + IPC local ou C ABI) serve, mas webrtc-rs/Oboe têm de ser trocados.
7. Tamanho: `.so` release ≈ 21 MB (arm64) / 23 MB (x86_64) sem split; dá para reduzir com `cargo-ndk` só em `arm64-v8a` e `opt-level = "z"`.
8. Compilar leva ~3–4 min por ABI numa máquina fria; `-Abis arm64-v8a` corta pela metade.

## Resultado dos testes no host (Windows)
`testes-core.ps1 -Release` (modo seguro, sem GPU; com `CMAKE_GENERATOR=Ninja` dentro do `vcvars64`): **382 passaram, 0 falharam, 41 ignorados** (os `#[ignore]` de sempre) em 149 s — o core desktop segue igual depois dos `cfg`. Observação: no modo debug com Ninja o Opus linka com o CRT de debug e falha (`_CrtDbgReportW`); isso é do gerador do cmake nesta máquina, não do código — use `-Release` ou o gerador do Visual Studio.
