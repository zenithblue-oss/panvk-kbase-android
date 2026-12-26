#!/usr/bin/env bash
# build.sh <branch> <out.so>: Android arm64 driver from src/<branch>, everything in RAM (tmpfs). Holds build.lock only while
# ninja or meson runs; above 75 C it stops, releases the lock, waits for 68 C and resumes.
set -u
S=${SCRATCH:?a directory in RAM}; W=$S/kbase-wake; B=$W/build; BR=${1:?branch}; OUT=${2:?out}
R=$HOME/repos/panvk-kbase-android; NDK=/opt/android-sdk/ndk/30.0.16248370
export TMPDIR=$W/tmp XDG_CACHE_HOME=$W/cache CCACHE_DISABLE=1 PYTHONDONTWRITEBYTECODE=1 GIT_OPTIONAL_LOCKS=0
export PATH=$R/build/host-tools/bin:$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH
export PKG_CONFIG_PATH=$R/work/android-deps/lib/pkgconfig:/var/tmp/panvk/spirv23-install/lib/pkgconfig
mkdir -p "$TMPDIR" "$XDG_CACHE_HOME"
for h in /sys/class/hwmon/hwmon*; do [ "$(cat $h/name)" = nvme ] && T=$h/temp1_input; done
[ -r "${T:-}" ] || { echo "no SSD sensor"; exit 4; }
exec 9>>"$S/build.lock"
mesa_build() { # a ninja or meson that is not known to work on another project
  local p d; for p in $(pgrep -x 'ninja|meson|samu'); do d=$(readlink /proc/$p/cwd)
    case $d in */other-project-1/*|*/other-project-2*) ;; *) [ -d /proc/$p ] && echo "$p"; return;; esac; done; }
ready() { # cool SSD, no other Mesa build, enough RAM, then the lock
  while :; do
    t=$(cat $T); o=$(mesa_build); f=$(df --output=avail -m /tmp | tail -1)
    [ "$f" -gt 1200 ] || { echo "only $f MB left in /tmp"; exit 5; }
    if [ "$t" -lt "72000" ] && [ -z "$o" ] && flock -n 9; then
      [ -z "$(mesa_build)" ] && return 0; flock -u 9
    fi
    echo "$(date +%T) wait: SSD $t other=${o:-none}"; sleep 10
  done; }
ready; git -C $W/src checkout -q "$BR" || exit 1
if [ ! -f $B/build.ninja ]; then
  rm -rf $B; mkdir -p $B; cp $R/build/android-bionic.cross.ini $W/cross.ini
  meson setup $B $W/src --cross-file $W/cross.ini --wrap-mode=nodownload \
    -Dbuildtype=release -Dplatforms=android,x11 -Dandroid-stub=true -Dandroid-strict=false \
    -Dgallium-drivers= -Dvulkan-drivers=panfrost -Dpanfrost-kmds=kbase -Dpanfrost-rust=false \
    -Dmesa-clc=system -Dprecomp-compiler=system -Dxlib-lease=disabled \
    -Degl=disabled -Dgles1=disabled -Dgles2=disabled -Dopengl=false \
    -Dglx=disabled -Dgbm=disabled -Dlibunwind=disabled -Dzstd=disabled \
    -Dcpp_link_args=-static-libstdc++ 9>&- > $W/setup.log 2>&1 || { tail -15 $W/setup.log; exit 1; }
fi
max=0
while :; do
  nice -n 19 ionice -c3 ninja -C $B -j1 src/panfrost/vulkan/libvulkan_panfrost.so 9>&- > $W/ninja.log 2>&1 & P=$!; hot=0
  while kill -0 $P 2>/dev/null; do t=$(cat $T); [ $t -gt $max ] && max=$t
    [ $t -ge 75000 ] && { kill -INT $P; hot=1; break; }; sleep 2; done
  wait $P; r=$?
  [ $hot = 1 ] || break
  flock -u 9; echo "$(date +%T) paused: SSD $t"; ready
done
flock -u 9; echo "$(date +%T) $BR rc=$r max=$max $(tail -1 $W/ninja.log | cut -c1-200)"
[ $r = 0 ] || { grep -m5 -A6 'error:' $W/ninja.log; exit $r; }
cp $B/src/panfrost/vulkan/libvulkan_panfrost.so "$OUT" && sha256sum "$OUT"
