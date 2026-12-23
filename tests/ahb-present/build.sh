#!/usr/bin/env bash
# build.sh <output dir>: builds ahb-present.apk there. BUILD_LOCK=<file>: hold this lock while building.
# Waits while the NVMe SSD is at 75 C or above and stops a running step if it gets that hot.
set -euo pipefail
OUT=${1:?output directory}; mkdir -p "$OUT"; OUT=$(cd "$OUT" && pwd)
HERE=$(cd "$(dirname "$0")" && pwd)
SDK=${ANDROID_HOME:-/opt/android-sdk}
BT=$SDK/build-tools/${BUILD_TOOLS:-36.0.0}
JAR=$SDK/platforms/${PLATFORM:-android-36}/android.jar
CC=$SDK/ndk/${NDK:-29.0.14206865}/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang
KEY=${KEYSTORE:-$HOME/.android/debug.keystore}

ssd() { local h; for h in /sys/class/hwmon/hwmon*; do if [ "$(<"$h/name")" = nvme ]; then cat "$h/temp1_input"; return; fi; done; echo "no nvme sensor" >&2; return 1; }
cool() { local t n=0; while t=$(ssd) || exit 1; [ "$t" -ge 75000 ]; do echo "SSD at $((t / 1000)) C, waiting"; [ $((++n)) -le 60 ] || { echo "SSD still hot after 20 min"; exit 1; }; sleep 20; done; }
# One build step: starts only when the SSD is cool, is killed and repeated if the SSD gets hot.
step() {
  local pid t rc
  while :; do
    cool; "$@" & pid=$!; rc=0
    while kill -0 $pid 2>/dev/null; do
      t=$(ssd) || { kill $pid; exit 1; }
      if [ "$t" -ge 75000 ]; then echo "SSD at $((t / 1000)) C: stopping ${1##*/}"; kill $pid; wait $pid 2>/dev/null || true; continue 2; fi
      sleep 0.2
    done
    wait $pid || rc=$?
    return $rc
  done
}

if [ -n "${BUILD_LOCK:-}" ]; then exec 9>"$BUILD_LOCK"; echo "waiting for the build lock"; flock -w 3600 9; fi
W=$OUT/work; rm -rf "$W"; mkdir -p "$W/lib/arm64-v8a" "$W/classes" "$W/dex"
C="-O2 -std=gnu11 -Wall -Wextra -Werror -Wno-unused-parameter -Wno-missing-field-initializers -Wl,-z,max-page-size=16384"
step "$CC" $C -fPIE -pie -o "$W/lib/arm64-v8a/libahbchild.so" "$HERE/jni/child.c" -lnativewindow -ldl
step "$CC" $C -fPIC -shared -o "$W/lib/arm64-v8a/libahbpresent.so" "$HERE/jni/app.c" -landroid -lnativewindow -lsync -llog -ldl
step "$BT/aapt2" link -I "$JAR" --manifest "$HERE/AndroidManifest.xml" -o "$W/base.apk"
step javac --release 11 -nowarn -Xlint:-options -cp "$JAR" -d "$W/classes" "$HERE/src/dev/zenithblue/ahbpresent/MainActivity.java"
step "$BT/d8" --min-api 28 --lib "$JAR" --output "$W/dex" "$W"/classes/dev/zenithblue/ahbpresent/*.class
(cd "$W/dex" && zip -q "$W/base.apk" classes.dex); (cd "$W" && zip -q -r base.apk lib)
step "$BT/zipalign" -f -p 4 "$W/base.apk" "$W/aligned.apk"
step "$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --out "$OUT/ahb-present.apk" "$W/aligned.apk"
step "$BT/apksigner" verify "$OUT/ahb-present.apk"
sha256sum "$OUT/ahb-present.apk"
