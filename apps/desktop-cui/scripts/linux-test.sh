#!/bin/bash
# Briks no Linux real (Ubuntu 24.04 / derivadas, sessao X11): instala dependencias, compila o core (Rust) e a UI (C), roda guardando o stderr.
#
#   bash scripts/linux-test.sh            # = tudo: deps + build   (depois: bash scripts/linux-test.sh run)
#   bash scripts/linux-test.sh deps       # so apt (pede sudo)
#   bash scripts/linux-test.sh build      # so compila (rustup se faltar; cmake -DBRIKS_LINUX_FULL=ON)
#   bash scripts/linux-test.sh run [args] # abre o app; stderr+stdout vao para ~/briks-teste/logs/briks-AAAAMMDD-HHMMSS.log
#   bash scripts/linux-test.sh report     # junta ambiente + logs + log do core num .tar.gz para mandar de volta
#   bash scripts/linux-test.sh pack       # empacota o que foi compilado em ~/briks-teste/briks-linux-x86_64.tar.gz (para outra maquina igual)
#
# Nada aqui publica, instala em /usr nem mexe em outro lugar que nao seja ~/briks-teste (saida) e ~/.local/share/Briks-CUI (dados do app).
# O app NAO foi executado em Linux antes (so compilado/ligado por cross-compile): espere bugs e MANDE O LOG.
set -u
HERE=$(cd "$(dirname "$0")/.." && pwd)            # apps/desktop-cui
OUT=${BRIKS_TESTE_DIR:-$HOME/briks-teste}          # tudo que e gerado fica aqui
BUILD=$OUT/build
LOGS=$OUT/logs
DATA=${XDG_DATA_HOME:-$HOME/.local/share}/Briks-CUI
mkdir -p "$OUT" "$LOGS"

say() { printf '\n== %s\n' "$*"; }
die() { printf 'ERRO: %s\n' "$*" >&2; exit 1; }

do_deps() {
  say "Dependencias (apt, pede sudo)"
  command -v apt-get >/dev/null || die "este script e para Ubuntu/Debian (apt-get)"
  sudo apt-get update || die "apt update falhou"
  # compilar: toolchain C, cmake, nasm (openh264), cabecalhos X11/GL/ALSA/Opus
  # rodar: libGL (Mesa), zenity (dialogos), xdg-utils (abrir link), libnotify-bin (aviso), som: alsa-utils/pulseaudio-utils + ponte ALSA->PipeWire
  sudo apt-get install -y build-essential cmake ninja-build pkg-config git curl nasm ca-certificates \
      libx11-dev libgl-dev libasound2-dev libopus-dev libssl-dev \
      libgl1 libgl1-mesa-dri mesa-utils x11-utils zenity xdg-utils libnotify-bin \
      alsa-utils pulseaudio-utils pipewire-alsa pipewire-pulse wireplumber v4l-utils \
      || die "apt install falhou"
  if ! command -v cargo >/dev/null && [ ! -x "$HOME/.cargo/bin/cargo" ]; then
    say "Rust (rustup, so no seu usuario)"
    curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --profile minimal || die "rustup falhou"
  fi
  echo "deps ok"
}

do_build() {
  export PATH="$HOME/.cargo/bin:$PATH"
  command -v cargo >/dev/null || die "cargo nao encontrado (rode: bash scripts/linux-test.sh deps)"
  say "Core (cargo build --release) - demora (webrtc, openh264...)"
  ( cd "$HERE/briks-core" && cargo build --release ) 2>&1 | tee "$OUT/build-core.log"
  [ "${PIPESTATUS[0]}" = 0 ] || die "core nao compilou. Mande $OUT/build-core.log"
  say "UI (cmake -DBRIKS_LINUX_FULL=ON; baixa a CUI do GitHub)"
  { cmake -S "$HERE" -B "$BUILD" -G Ninja -DCMAKE_BUILD_TYPE=Release -DBRIKS_LINUX_FULL=ON \
        -DBRIKS_CORE_BIN="$HERE/briks-core/target/release/briks-core" \
    && cmake --build "$BUILD" --target briks_cui; } 2>&1 | tee "$OUT/build-ui.log"
  [ "${PIPESTATUS[0]}" = 0 ] || die "UI nao compilou. Mande $OUT/build-ui.log"
  [ -x "$BUILD/briks_cui" ] || die "briks_cui nao foi gerado"
  [ -x "$BUILD/briks-core" ] || cp "$HERE/briks-core/target/release/briks-core" "$BUILD/briks-core"
  say "Pronto: $BUILD/briks_cui  (rode: bash scripts/linux-test.sh run)"
}

# Cabecalho de ambiente: vai no topo de cada log e do relatorio.
env_info() {
  echo "data:        $(date -Is)"
  echo "kernel:      $(uname -srm)"
  echo "distro:      $(. /etc/os-release 2>/dev/null; echo "${PRETTY_NAME:-?}")"
  echo "sessao:      XDG_SESSION_TYPE=${XDG_SESSION_TYPE:-?} DISPLAY=${DISPLAY:-} WAYLAND_DISPLAY=${WAYLAND_DISPLAY:-} DESKTOP=${XDG_CURRENT_DESKTOP:-?}"
  echo "glibc:       $(ldd --version 2>/dev/null | head -1)"
  echo "GL:          $(glxinfo -B 2>/dev/null | grep -E 'OpenGL (renderer|version|core profile version)' | tr '\n' ';')"
  echo "audio:       $(pactl info 2>/dev/null | grep -E 'Server Name|Default (Sink|Source)' | tr '\n' ';')"
  echo "dispositivos de captura (arecord -l):"; arecord -l 2>&1 | head -12
  echo "git:         $(git -C "$HERE" log --oneline -1 2>/dev/null)"
}

do_run() {
  [ -x "$BUILD/briks_cui" ] || die "nao compilado ainda (rode: bash scripts/linux-test.sh build)"
  [ -n "${DISPLAY:-}" ] || die "sem DISPLAY: abra uma sessao grafica X11 (na tela de login escolha 'Ubuntu on Xorg' / 'X11')"
  [ "${XDG_SESSION_TYPE:-x11}" = wayland ] && echo "AVISO: sessao Wayland. Funciona via XWayland, mas o teste de verdade e em X11." >&2
  local log="$LOGS/briks-$(date +%Y%m%d-%H%M%S).log"
  { echo "### briks_cui $*"; env_info; echo "### saida do app (stdout+stderr) abaixo"; } > "$log"
  say "Abrindo. Log: $log"
  cd "$BUILD"   # assets/ e briks-core ficam ao lado do executavel
  # RUST_BACKTRACE e RUST_LOG pegam o stderr do core (filho do app) quando ele herda o terminal/pipe
  RUST_BACKTRACE=1 RUST_LOG="${RUST_LOG:-info}" ./briks_cui "$@" >> "$log" 2>&1
  local rc=$?
  echo "### saiu com codigo $rc" | tee -a "$log"
  [ $rc -ge 128 ] && echo "### morto por sinal $((rc-128)) (139 = SIGSEGV). Rode: bash scripts/linux-test.sh report" | tee -a "$log"
  echo "Log: $log"
  return $rc
}

do_report() {
  local dir; dir=$(mktemp -d); local pk="$OUT/briks-relatorio-$(date +%Y%m%d-%H%M%S).tar.gz"
  env_info > "$dir/ambiente.txt" 2>&1
  cp -r "$LOGS" "$dir/logs" 2>/dev/null
  cp "$OUT"/build-*.log "$dir/" 2>/dev/null
  # log/dados do core (sem tocar nas contas/chaves: so arquivos .log e .txt)
  mkdir -p "$dir/dados-core"
  find "$DATA" -maxdepth 2 \( -name '*.log' -o -name '*.txt' -o -name 'sistema.cfg' \) -exec cp --parents {} "$dir/dados-core" \; 2>/dev/null
  ( cd "$dir" && tar czf "$pk" . )
  rm -rf "$dir"
  echo "Relatorio: $pk  (nao inclui senhas nem chaves; confira com: tar tzf '$pk')"
}

do_pack() {
  [ -x "$BUILD/briks_cui" ] || die "nao compilado ainda"
  local st="$OUT/pack/briks-linux-x86_64"; rm -rf "$OUT/pack"; mkdir -p "$st"
  cp "$BUILD/briks_cui" "$BUILD/briks-core" "$st/"; cp -r "$BUILD/assets" "$st/"
  cp "$HERE/scripts/linux-test.sh" "$st/"; cp "$HERE/docs/TESTE-LINUX.md" "$st/" 2>/dev/null
  tar czf "$OUT/briks-linux-x86_64.tar.gz" -C "$OUT/pack" briks-linux-x86_64
  echo "Pacote: $OUT/briks-linux-x86_64.tar.gz (precisa de libX11, libGL, libasound2 e libopus0 na maquina de destino)"
}

case "${1:-all}" in
  all)    do_deps && do_build ;;
  deps)   do_deps ;;
  build)  do_build ;;
  run)    shift; do_run "$@" ;;
  report) do_report ;;
  pack)   do_pack ;;
  *) sed -n '2,12p' "$0"; exit 2 ;;
esac
