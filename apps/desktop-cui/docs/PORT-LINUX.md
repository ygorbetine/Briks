# Port para Linux x86_64: levantamento (briks 1.6.14)

Estado verificado nesta máquina (Windows 11): sem WSL, sem Docker, sem alvo `x86_64-unknown-linux-gnu` no rustup, sem gcc/zig. Nada de Linux foi compilado ainda; o que segue é leitura de código.
Nem `cargo check --target x86_64-unknown-linux-gnu` serve sozinho: os build scripts de opus, rusqlite (bundled), ring e openh264 precisam de um compilador C para o alvo.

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
1. Instalar toolchain de validação (WSL2 Ubuntu 24.04 + build-essential, cmake, libx11-dev, libasound2-dev, libopus-dev, pkg-config, rustup).
2. Core compila e `cargo test` passa em Linux (stubs).
3. `plat.h` + CMake Linux, UI abre e fala com o core.
4. libsecret, notificações, bandeja, atalhos X11.
5. Captura (PipeWire portal) e câmera (v4l2).
6. Empacotamento (AppImage) e atualizador.
