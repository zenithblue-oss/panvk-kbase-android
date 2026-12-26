#!/bin/sh
# Build vkd3d-proton's own D3D12 test program (tests/d3d12*.c, LGPL-2.1-or-later) at
# 2230755878b01993b4b82d0ac0c0624f3ab4d333 + vkd3d-tests-panplay.patch (only tests/d3d12.c), standalone with llvm-mingw.
# The shaders are the fxc/dxc blobs checked in under tests/shaders. Submodules needed: khronos/*. Host tool: widl (Wine).
# usage: build-vkd3d-tests.sh <patched vkd3d-proton tree> <out dir> [x86_64|arm64ec ...]
set -eu
SRC=$1
OUT=$2
shift 2
ARCHES=${*:-x86_64}
MINGW=${MINGW:?set MINGW to the llvm-mingw 20260922 directory}
export SOURCE_DATE_EPOCH=${SOURCE_DATE_EPOCH:-1}
mkdir -p "$OUT/gen"
for f in "$SRC"/include/vkd3d_*.idl; do
    [ "$(basename "$f")" = vkd3d_unknown.idl ] || widl -h -o "$OUT/gen/$(basename "$f" .idl).h" "$f"
done
for arch in $ARCHES; do
    CC=$MINGW/bin/$arch-w64-mingw32-clang
    B=$OUT/obj-$arch
    mkdir -p "$B"
    objs=
    # the tests/meson.build source list (d3d12_invalid_usage.c is not in it), plus the vkd3d-common helpers
    for f in "$SRC"/tests/d3d12*.c "$SRC"/libs/vkd3d-common/*.c; do
        [ "$(basename "$f")" != d3d12_invalid_usage.c ] || continue
        o=$B/$(basename "$f" .c).o
        [ "$o" -nt "$f" ] || "$CC" -std=c11 -O2 -DNDEBUG -D_GNU_SOURCE -D_WIN32_WINNT=0x600 -DPACKAGE_VERSION='"3.1.0"' \
            -DVKD3D_NO_TRACE_MESSAGES -fvisibility=hidden -w -I"$OUT/gen" -I"$SRC/include" -I"$SRC/include/private" \
            -I"$SRC/khronos/Vulkan-Headers/include" -I"$SRC/khronos/SPIRV-Headers/include" -c "$f" -o "$o"
        objs="$objs $o"
    done
    "$CC" -static -s -mconsole -Wl,--no-insert-timestamp -o "$OUT/vkd3d-tests-$arch.exe" $objs \
        -ld3d12 -ldxgi -lversion -lpathcch -lpsapi -lntdll -luser32 -lgdi32 -lole32 -luuid
    echo "built $OUT/vkd3d-tests-$arch.exe"
done
