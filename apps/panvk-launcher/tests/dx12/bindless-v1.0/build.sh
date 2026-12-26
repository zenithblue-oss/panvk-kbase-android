#!/bin/sh
# build.sh LLVM_MINGW_DIR OUT_DIR: build the helper DLL and its self-check (run test.exe under Wine).
set -e
cd "$(dirname "$0")"
CC="$1/bin/x86_64-w64-mingw32-clang -O2 -Wall -s -static"
$CC -shared -Wl,--no-insert-timestamp -o "$2/d3dcompiler_47.dll" d3dcompiler_47.c d3dcompiler_47.def -lcabinet
$CC -o "$2/test.exe" test.c -lcabinet
