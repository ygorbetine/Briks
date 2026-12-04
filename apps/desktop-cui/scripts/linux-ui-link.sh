#!/bin/bash
# Compila e LINKA o briks_cui para Linux x86_64 a partir do Windows (ou de qualquer lugar com zig), sem cmake e sem uma maquina Linux.
# Serve para provar que tudo compila e liga; NAO executa nada (o binario so roda num Linux real, com X11 + GL).
#
#   ZIG=caminho/do/zig  CUI_SRC=pasta-do-CUI-ja-com-patches  SYSROOT=pasta-com-usr/include/X11-e-libX11.so  bash scripts/linux-ui-link.sh [saida]
#
# CUI_SRC: clone de github.com/yappologistic/CUI no commit do CMakeLists com os patches de patches/ aplicados (patches/apply.cmake).
# SYSROOT: libx11-dev, x11proto-dev, libx11-6, libxcb1, libxau6, libxdmcp6, libbsd0 do Ubuntu 20.04 extraidos (so cabecalhos e .so do X11).
set -e
: "${ZIG:?defina ZIG}"; : "${CUI_SRC:?defina CUI_SRC}"; : "${SYSROOT:?defina SYSROOT}"
OUT=${1:-briks_cui}
HERE=$(cd "$(dirname "$0")/.." && pwd)
TMP=${TMPDIR:-/tmp}/briks-linux-link; mkdir -p "$TMP/ui" "$TMP/cui"
T="-target x86_64-linux-gnu.2.31"
VER=$(sed -n 's/.*BRIKS_VERSION "\([0-9.]*\)".*/\1/p' "$HERE/CMakeLists.txt" | head -1)

# fora: Win32/GDI/Media Foundation do comeco ao fim (a interface Linux deles esta em src/plat/linux_stubs.c)
EX=" glass tray winstate titlebar overlay_host hotkeys_win hotkeys_ovl firewall toastwin media_preview sons overlay plat_win32 "
fail=0
for f in "$HERE"/src/*.c "$HERE"/src/plat/plat_posix.c "$HERE"/src/plat/linux_ui.c "$HERE"/src/plat/linux_stubs.c; do
  b=$(basename "$f" .c); case "$EX" in *" $b "*) continue;; esac
  "$ZIG" cc $T -c -o "$TMP/ui/$b.o" -Wno-everything "-DBRIKS_APP_VERSION=\"$VER\"" -I "$HERE/src/plat/compat" -I "$HERE/src" -I "$CUI_SRC/include" "$f" || { echo "FALHOU $b"; fail=1; }
done
[ $fail = 0 ] || exit 1

cd "$CUI_SRC"
for f in src/cui_*.c src/render/cui_render_sw.c src/render/cui_render_gl.c src/platform/cui_app.c src/platform/cui_dialogs.c src/platform/cui_app_x11.c; do
  case "$(basename $f)" in cui_bidi.c|cui_shape.c) continue;; esac   # so com CUI_TEXT_SHAPING (desligado)
  "$ZIG" cc $T -std=gnu99 -O1 -c -o "$TMP/cui/$(basename $f .c).o" -ffunction-sections -fdata-sections -Iinclude -Isrc -I"$SYSROOT/usr/include" "$f" || { echo "FALHOU $f"; exit 1; }
done
L="$SYSROOT/usr/lib/x86_64-linux-gnu"
"$ZIG" cc $T -o "$OUT" "$TMP"/ui/*.o "$TMP"/cui/*.o -L"$L" -lX11 -ldl -lm -lpthread
echo "ligou: $OUT (nao executado)"
