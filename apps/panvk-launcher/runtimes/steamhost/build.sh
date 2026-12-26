#!/bin/sh
# Build steamhost-x86_64.exe (PanVK project code, MIT). The result is checked in as app/src/main/assets/builtin/steamhost-x86_64.exe.
# usage: MINGW=<llvm-mingw> build.sh <out dir>        then: python3 -I test.py <out dir> (needs Wine)
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
MINGW=${MINGW:-/var/tmp/panvk/components-build/llvm-mingw-20260922-ucrt-ubuntu-22.04-x86_64}
export SOURCE_DATE_EPOCH=${SOURCE_DATE_EPOCH:-1}
mkdir -p "$1/Steam/package"
CC="$MINGW/bin/x86_64-w64-mingw32-clang -O2 -Wall -Wextra -Werror -s"
$CC -municode "$HERE/steamhost.c" -o "$1/steamhost-x86_64.exe" -ladvapi32
$CC -shared "$HERE/fakeclient.c" -o "$1/Steam/steamclient64.dll"
$CC -shared "$HERE/faketier0.c" -o "$1/Steam/tier0_s64.dll"
$CC "$HERE/fakegame.c" -o "$1/fakegame.exe" -ladvapi32
sha256sum "$1/steamhost-x86_64.exe"
