# briks-core no Android — viabilidade técnica (parcial)

Estado: **análise estática + `cargo check` sem NDK**. A compilação completa está bloqueada por falta do Android NDK (ver "Bloqueio").
Branch: `mobile-core-android` (base `briks-dev` a490046). Alvo de build fora do repo: `A:\t\bd-android`.

## Ambiente encontrado
| Item | Situação |
|---|---|
| Android NDK / SDK / `ANDROID_NDK_HOME` | **ausentes** (Java existe no PATH) |
| `rustup target` | instalados `aarch64-linux-android` e `x86_64-linux-android` (pequeno, reversível: `rustup target remove ...`) |
| `cargo-ndk` | instalado 4.1.2 (`cargo uninstall cargo-ndk` reverte) |
| Disco | `A:` com ~20 GB livres (NDK r27 ≈ 700 MB zip / ~2 GB extraído) |

## O que o `cargo check --target aarch64-linux-android` mostrou
Todas as crates Rust puras passaram da resolução de dependências para o alvo (a árvore para Android já exclui `windows*`, `windows-capture`, `openh264`, `memmap2`, que estão em `[target.'cfg(windows)']`). Falharam **apenas** build scripts que precisam de clang do NDK:

1. `ring` 0.17 (via rustls, webrtc-dtls, rcgen, stun) — precisa de `aarch64-linux-android-clang`.
2. `libsqlite3-sys` (rusqlite `bundled`) — idem.
3. `audiopus_sys` (crate `opus`) — idem (cmake/clang; vem com libopus empacotada).
4. `oboe-sys` (cpal 0.15 no Android usa Oboe, C++) — idem.

Esses quatro **não são erros de código**, são "compilador C não encontrado". Com o NDK (cargo-ndk define `CC_*`/`AR_*`) devem compilar; `ring` e `rusqlite` bundled são conhecidos por funcionar no Android; `oboe-sys` compila Oboe do fonte e exige NDK com libc++; `audiopus_sys` costuma exigir `cmake` + toolchain file do NDK (ponto de risco).

## O que quebra em código (previsto, ainda não compilado)
O core é um **binário** (`main.rs`, sem `lib.rs`) escrito para Windows; só ~4 arquivos têm `cfg`. Usos de APIs Windows sem `cfg` (contagem de ocorrências de `windows::`/`windows_sys`/`windows_capture`/`openh264`/`memmap2`):

`capture.rs` 14, `procaudio.rs` 12, `video.rs` 11, `gpuconv.rs` 8, `mfenc.rs` 8, `camera.rs` 5, `probe.rs` 3, `share.rs` 2, `main.rs` 1 (`watch_parent`: `OpenProcess`/`WaitForSingleObject`), mais testes. Também `accounts`/`atrest` podem usar DPAPI (`Win32_Security_Cryptography`) para a chave local — a conferir.

Correção mínima proposta (sem mudar o Windows): marcar esses módulos com `#[cfg(windows)]` e prover stubs `#[cfg(not(windows))]` que devolvem "indisponível" (captura de tela, áudio por processo, encoder MF/H264, GPU) — o desenho já tem caminho análogo para o branch Linux (`briks-linux`). No Android: chave local via Android Keystore (passada pela casca Kotlin) em vez de DPAPI; `watch_parent` vira no-op (o core roda dentro do processo do app).

## Superfície para FFI
- **Não há C ABI**: nenhum `extern "C"`, `no_mangle` ou `cdylib`. A CUI fala com o core como **processo filho** por **TCP 127.0.0.1 + JSON por linha** (`ipc.rs`: `bind()`, `serve()`, primeiro comando `hello` com `BRIKS_CORE_TOKEN`; eventos `{"ev":...}`, comandos `{"cmd":...}`).
- Em Android não se pode (e não convém) lançar binário filho. Caminho recomendado, de menor esforço: **transformar o core em `crate-type = ["cdylib","rlib"]`** com um `lib.rs` expondo `start(data_dir, token) -> port` (equivale ao `serve-ipc` de hoje), via JNI (`jni` crate, ~3 funções: `nativeStart`, `nativeStop`, e senha/chaves). A casca Kotlin conecta ao socket local e reutiliza **o protocolo JSON existente sem reescrever a API**.
- UniFFI só compensaria se a API fosse exposta como chamadas tipadas; o protocolo atual é JSON dinâmico enorme (26 mil linhas, dezenas de comandos) — gerar UniFFI exigiria redesenhar. Recomendação: **JNI mínimo + IPC JSON local** agora; avaliar UniFFI só se a API for tipada depois.

## Ainda falta (além de compilar)
- **Áudio**: cpal→Oboe funciona em Android (AAudio/OpenSL), mas exige permissão `RECORD_AUDIO`, foreground service e roteamento (alto-falante/fone); AEC (`aec.rs`) e RNNoise (`nnnoiseless`, Rust puro) devem rodar.
- **Vídeo/transmissão**: captura de tela = MediaProjection (Kotlin); câmera = CameraX; encode via MediaCodec (JNI) em vez de `openh264`/Media Foundation. Decodificação H264 no Android: MediaCodec.
- **WebRTC**: `webrtc = 0.12` (webrtc-rs) é Rust puro (+ring): compila para Android em princípio; precisa testar ICE/TURN em rede móvel.
- **LiveKit/SFU**: é o próprio `sfu.rs` sobre WebRTC — herda o mesmo estado.
- Diretório de dados (`BRIKS_CORE_DATA`) vindo de `Context.filesDir`; TLS roots já usam `webpki-roots` (sem depender do SO).
- Tamanho: binário em release com `rusqlite bundled`, webrtc e opus ≈ 15–25 MB por ABI (estimativa).

## Bloqueio e próximos passos
1. **Instalar o NDK** (r27c, `ANDROID_NDK_HOME`, ~2 GB em disco; precisa de autorização para o download) — única coisa que impede o `cargo ndk -t arm64-v8a -t x86_64 build`.
2. Rodar `cargo ndk build`, tratar erros de `cfg` listados acima com stubs `not(windows)`.
3. Rodar `cargo test` no host (Windows) para provar não-regressão.
4. Criar `lib.rs` + `cdylib` + JNI e um app Kotlin "hello" que sobe o core e faz `hello`/login via IPC.
5. Spike de áudio (cpal/Oboe) num aparelho real.
