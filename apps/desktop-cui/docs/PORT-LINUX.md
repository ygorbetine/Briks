# Port para Linux x86_64: levantamento (briks 1.6.14)

## 0. O que foi feito e verificado
Esta máquina (Windows 11) não tem WSL2 utilizável (virtualização desligada), então a validação foi **`cargo check --target x86_64-unknown-linux-gnu`**
com o zig 0.17.1 como compilador C cruzado. Resultado: **o `briks-core` compila para Linux (binário e testes)**. **Nada foi executado em Linux**
(nem `cargo build` linkado, nem `cargo test`): isso exige Linux de verdade ou WSL.
Para repetir: `scripts/linux-check.ps1` (usa zig, cmake/ninja do Visual Studio e um pkg-config falso para o alsa; o opus é pulado com
`LIBOPUS_LIB_DIR`, porque `check` não liga). Em Linux real basta `cargo build --release` (precisa de `libasound2-dev`, `libopus-dev`, `cmake`, `nasm`).

Mudanças no core (Windows inalterado; `cfg(windows)` / `cfg(not(windows))`):
- `dirs.rs` novo: `%APPDATA%`/`%LOCALAPPDATA%` no Windows, XDG (`~/.local/share/Briks-CUI`) no Linux. Usado por ipc, import, netlog, mesh.
- `accounts/store.rs`: no Linux, o protetor deixa de recusar tudo: chave de 32 bytes em `.briks-key` (0600) + ChaCha20-Poly1305. **Provisório** (libsecret é o destino); sem isso contas e histórico não salvavam.
- `mfenc.rs`: `MfEnc`/`MfDec` viram stubs que falham em `new` (o código já cai no openh264); `FaultKind`, `nals`, `i420_to_nv12` são comuns.
- `Cargo.toml`: `openh264` e `memmap2` saem de `cfg(windows)` (H.264 por software e quadros em memória compartilhada funcionam no Linux).
- `capture.rs`: tela/janela só no Windows; no Linux `Screen`/`Window` devolvem erro claro e `list_sources` vem vazio. Fontes de teste e câmera falsa seguem iguais.
- `camera.rs`: webcam real só no Windows; no Linux lista vazia e erro claro (falta V4L2). `gpuconv` (D3D11) só Windows.
- `procaudio.rs`: captura por processo só no Windows (no Linux: lista vazia, `process_loopback_supported=false`); mixagem/Opus/`TestBeep` são comuns.
- `share::cpu_ms`, `robust::proc_stats`, vigia do processo pai: versões `/proc` no Linux.

## Levantamento original (leitura de código)

## 1. Core Rust (`briks-core`, ~26 mil linhas)
Já preparado: `accounts/store.rs` (DPAPI com `cfg(windows)` e fallback "indisponível"), `attachq/history/outbox/probe` com trechos `cfg(windows)`. `cpal`, `opus`, `rusqlite`, `webrtc`, `ureq`, `nnnoiseless`, `lewton` são portáveis.

| Ponto | Arquivo | Linux | Ação |
|---|---|---|---|
| Pastas `%APPDATA%`/`%LOCALAPPDATA%` | ipc, import, netlog, mesh | XDG (`$XDG_DATA_HOME`/`~/.local/share/Briks-CUI`, `dirs`) | trocar por uma função `data_dir()` única (fácil) |
| DPAPI / `atrest` (cifra do histórico e da caixa de saída) | accounts/store.rs, atrest.rs | libsecret (Secret Service) para guardar uma chave + ChaCha20 (já é dependência) | hoje `seal_line` devolve None e NÃO grava; precisa do backend novo, senão histórico não persiste |
| H.264 openh264 + memmap2 | video.rs | portáveis (feature `source` compila com cc/nasm) | mover de `[target.'cfg(windows)']` para dependências gerais (fácil) |
| Captura de tela (windows-capture/DXGI) | capture.rs 639 l. | PipeWire via xdg-desktop-portal (Wayland) / X11 (xcap, XShm) | desativar com mensagem; depois crate `ashpd`+`pipewire` (médio/grande) |
| Câmera (Media Foundation) | camera.rs 360 l. | V4L2 (crate `v4l`) | desativar; depois v4l2 (médio) |
| Codificador/decodificador MF H264 (hardware) | mfenc.rs 583 l. | openh264 por software; VAAPI depois | usar caminho software já existente (fácil) |
| Conversão GPU D3D11 BGRA->NV12 | gpuconv.rs | conversão por CPU | desativar GPU, usar CPU (fácil) |
| Áudio por processo (WASAPI process loopback) | procaudio.rs 406 l. | não existe equivalente por app; PipeWire permite monitor por stream, é frágil | recurso desativado no Linux; áudio do sistema pelo monitor do PulseAudio/PipeWire (depois) |
| Contadores de CPU/handles/threads (GetProcessTimes, ToolHelp) | share.rs, probe.rs, robust.rs | `/proc/self/{stat,status}` | trivial |
| Vigia do processo pai (OpenProcess/WaitForSingleObject) | main.rs:105 | `prctl(PR_SET_PDEATHSIG)` ou pipe de stdin fechando | pequeno |
| Áudio de entrada/saída (cpal) | audio.rs | cpal usa ALSA (PipeWire/Pulse via plugin alsa); pede `libasound2-dev` | funciona; AEC/RNNoise são Rust puro |

Ordem no core: (1) data_dir XDG, (2) cfg nos módulos Windows-only com stubs que devolvem erro claro ("indisponível no Linux"), (3) openh264/memmap2 geral, (4) /proc, (5) libsecret. Isso entrega um core que conecta, faz chat, DM, grupos e áudio, sem tela/câmera.

## 2. UI C (`src`, ~25,8 mil linhas, 66 arquivos, 61 incluem windows.h)
- CUI (e8688b8) tem backends **X11 (GLX/OpenGL 3.3, ou XPutImage), SDL2 e GLFW**; Wayland via SDL2/GLFW ou XWayland. O CMake do CUI já escolhe x11 em Linux sozinho. Ou seja, janela + render de widgets não são problema.
- O problema é o código próprio do Briks, que usa Win32 direto. Não há camada de abstração (`sysint.h` é só interface de testes):
  - Processo/pipes do core: core.c, backend.c (CreateProcess/CreatePipe, vigia órfão por ToolHelp) -> fork/exec + pipes. Pequeno.
  - HTTP: update.c, backend.c, ginvite etc. (WinHttp) -> libcurl ou chamar o core/ureq via IPC. Médio.
  - Cripto/aleatório: BCrypt -> getrandom/OpenSSL. Pequeno.
  - Registro do Windows (winstate.c, firewall.c, notify, sons): -> arquivo de configuração XDG; firewall.c não se aplica.
  - Bandeja (tray.c, Shell_NotifyIcon) -> StatusNotifierItem/libayatana (ou desativar). Notificações (toastwin/notify) -> libnotify/D-Bus.
  - Atalhos globais (hotkeys_win/rt, RegisterHotKey) -> X11 XGrabKey; no Wayland não existe sem portal GlobalShortcuts.
  - Overlay (overlay.c 1231 l., overlay_host.c), glass.c (DWM acrílico), titlebar.c (barra própria/DWM) -> desativar ou reescrever (overlay sobre jogos não existe no Linux; glass/DWM só cosmético).
  - Instalador/atualizador (update.c, briks.rc, NSIS): -> AppImage/.deb, atualização desativada.
  - Mídia (media_preview.c, sons.c usa MF/winmm para tocar sons) -> miniaudio ou o core.
  - Pasta de dados/`SHGet*` (storage.c, account.c) -> XDG.
- Estimativa: 40+ dos 61 arquivos mexem em Win32 só por tipos/paths (portável com um `plat.h` fino); ~12 têm lógica genuinamente Windows (overlay, tray, hotkeys, winstate, update, firewall, glass, titlebar, toastwin, volume_ctl, media_preview, core/backend).
- Recomendação: **não reescrever**. Criar `src/plat/{win32,posix}.c` com ~25 funções (spawn, pipes, http, random, dirs, kv-config, tocar som, notificar, bandeja) e deixar overlay/glass/tray/hotkeys como no-op no Linux na primeira versão. Estimativa: UI mínima rodando em Linux (login, chat, chamadas de voz) em 3 a 4 semanas de trabalho; paridade de tela/câmera/overlay depende do core (mais 3 a 5 semanas).

## 3. Riscos
- Wayland: captura de tela só via portal (pede permissão a cada vez), atalhos globais indisponíveis.
- Sem hardware para validar: precisa de uma VM/WSL com PipeWire e GUI (WSLg serve para X11/OpenGL via Mesa).
- libsecret depende de keyring ativo (comum em GNOME/KDE, incomum em WMs puros); precisa de fallback com senha.
- CMake do Windows não pode regredir: todo `if(WIN32)` novo mantém o ramo atual intacto.

## 4. Ordem sugerida
1. Habilitar virtualização e instalar WSL2 Ubuntu 24.04 (build-essential, cmake, nasm, libx11-dev, libasound2-dev, libopus-dev, pkg-config, rustup).
2. (feito: compila) Rodar `cargo build --release` e `cargo test` em Linux de verdade; corrigir o que só aparece em execução.
3. `plat.h` + CMake Linux, UI abre e fala com o core.
4. libsecret, notificações, bandeja, atalhos X11.
5. Captura (PipeWire portal) e câmera (v4l2).
6. Empacotamento (AppImage) e atualizador.

## 5. Camada `src/plat/` (feito, passo 3 da ordem sugerida, parte 1)
- `plat.h`: interface mínima (threads/mutex, aleatório, pastas XDG/AppData, config chave-valor, processo filho com pipes, TCP local, HTTP simples, som, notificação). `plat_win32.c` é o código antigo de `core.c`/`backend.c`/`storage.c` movido (Job Object, WinHTTP, Winsock, FindFirstFile); `plat_posix.c` usa fork/exec + pipes, sockets BSD (HTTP/1.1 com chunked, sem libcurl), getrandom, XDG, `notify-send` e `paplay`/`pw-play`/`aplay`.
- `core.c`, `backend.c`, `storage.c` não incluem mais `windows.h`. Diferenças de comportamento no Windows: o ambiente da UI não guarda mais `BRIKS_LOCAL_TOKEN`/`BRIKS_DATA_DIR`/`BRIKS_PARENT_PID` depois de iniciar o filho (são restaurados).
- Linux: o filho morre com a UI pelo stdin que fecha + `BRIKS_PARENT_PID` (não `PDEATHSIG`, que vale por thread). `plat_kill_orphans` só pega filhos do init/pai morto (não "subreaper").
- CMake fora do Windows configura só os testes puros (richtext, sons_util, callhist+json, nudge, ppres, plat) e `-DBRIKS_LINUX_FULL=ON` ainda dá FATAL_ERROR. `safety_test` e `hotkey_test` ficam de fora (precisam do CUI / `hotkeys_win`).
- Sem Linux nesta máquina: `scripts/linux-ui-check.ps1` só compila (zig); **os testes não foram executados em Linux**. No Windows, `briks_plat_test` passa.
- Ainda não migrados para `plat_*`: `update.c`, `winstate.c`, `notify.c`/`sons.c` (som), `account.c`, `ginvite.c`, `settings.c` e demais (ainda usam `MAX_PATH`/Win32).
