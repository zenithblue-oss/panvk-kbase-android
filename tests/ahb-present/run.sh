#!/usr/bin/env bash
# run.sh <serial> <ahb-present.apk> <result dir> <driver.so> <sha256 or its start> [<driver2.so> <sha256>]: installs the
# test once, runs every mode at each FPS, pulls and reports. The second driver runs at the last FPS only, and is dropped when it would
# end later than LIMIT=690 seconds after the start. Always uninstalls the test and deletes its driver file at the end, also after an error. FPS="60 120" MODES="cpuwait fence copy copyu" SECS=30 LOAD=4
# copy and copyu are the CPU copies PanPlay makes today, with cached and uncached GPU readback.
# CHECK=<n>: compare every n-th frame for the whole run (a soak: SECS=600 CHECK=60); its CPU numbers do not count.
# Writes to the device: this test app, its own files, /data/local/tmp/ahbpresent-driver.so.
set -euo pipefail
S=${1:?serial}; APK=${2:?apk}; OUT=${3:?result dir}; DRV=${4:?driver.so}; SHA=${5:?expected sha256}; DRV2=${6:-}; SHA2=${7:-}
P=dev.zenithblue.ahbpresent; TMP=/data/local/tmp/ahbpresent-driver.so
SECS=${SECS:-30}; HERE=$(cd "$(dirname "$0")" && pwd)
sh_() { adb -s "$S" shell "$1" </dev/null | tr -d '\r'; }
refuse() { echo "REFUSE: $*"; exit 3; }
sum_of() { sha256sum "$1" | cut -d' ' -f1; }
check_sum() { local s; s=$(sum_of "$1"); [ -n "$2" ] && case $s in "$2"*) ;; *) false;; esac || refuse "$1 has sha256 $s, not '$2'"; }
check_sum "$DRV" "$SHA"; [ -z "$DRV2" ] || check_sum "$DRV2" "$SHA2"

L=/var/tmp/panvk/test-$S.lock
if [ -f "$L" ]; then exec 9<"$L"; flock -n 9 || refuse "another session holds $L"; fi
case $(sh_ 'getprop ro.product.device') in duchamp|TB336FU) ;; *) refuse "$S is not one of the two test devices";; esac
[ "$SECS" -ge 25 ] || refuse "SECS must be at least 25"
sh_ 'dumpsys power' | grep 'mWakefulness=Awake' >/dev/null || refuse "screen is off"
WINE=$(sh_ 'ps -A -o NAME' | grep -iE '\.exe$|wineserver' || true); [ -z "$WINE" ] || refuse "Wine is running"

cleanup() {
  adb -s "$S" uninstall $P </dev/null || true; sh_ "rm -f $TMP" || true
  LEFT=$(sh_ "pm list packages $P; ls $TMP 2>/dev/null; echo end" || true)
  [ "$LEFT" = end ] && echo "cleanup ok" || echo "CLEANUP NOT CONFIRMED: check $P and $TMP on the phone"
  sh_ 'df -h /data' || true
}
# Waits for a line in the results; fails when the time is over or the app is gone.
wait_for() {
  local t=0
  until sh_ "cat $r/results.txt 2>/dev/null" | grep -E "$1" >/dev/null; do
    sleep 1; t=$((t + 1)); [ $t -lt "$2" ] || { echo "timeout"; return 1; }
    [ $t -lt 5 ] || [ -n "$(sh_ "pidof $P" || true)" ] || { echo "the app died"; return 1; }
  done
}
sh_ 'df -h /data'
trap cleanup EXIT; trap 'exit 130' INT TERM HUP
timeout 120 adb -s "$S" install -r "$APK" </dev/null || { echo "INSTALL NOT CONFIRMED or failed"; exit 4; }
HZ=$(sh_ 'getconf CLK_TCK')
ticks() { sh_ 'cat /proc/$(pidof surfaceflinger)/stat' | awk '{print $14 + $15}'; }

run_driver() { # <driver.so> <fps list> <result dir>
local SUM fps mode n d a b ok out=$3; SUM=$(sum_of "$1"); mkdir -p "$out"
adb -s "$S" push "$1" $TMP </dev/null; sh_ "chmod 644 $TMP"
[ "$(sh_ "sha256sum $TMP" | cut -d' ' -f1)" = "$SUM" ] || refuse "the driver on the phone has another sha256"
echo "driver on the phone: $SUM"
for fps in $2; do for mode in $MODES; do
  n=$fps-$mode; r=/sdcard/Android/data/$P/files/$n; d=$out/$n
  [ ! -e "$d" ] || refuse "$d exists"
  echo "== $n"
  sh_ "am force-stop $P; rm -rf $r; am start -n $P/.MainActivity --es driver $TMP --es out $n --es modes $mode --es target ${TARGET:-auto} --ei fps $fps --ei secs $SECS --ei load ${LOAD:-4} --ei check ${CHECK:-0}" >/dev/null
  mkdir "$d"
  wait_for '^child: (target|readback)|^DONE' 60 || { adb -s "$S" logcat -d -t 2000 </dev/null >"$d/logcat.txt"; exit 1; }
  sleep 5; a=$(ticks || true); sleep 10; b=$(ticks || true) # inside the measured part; nothing else runs here
  [ -n "$a" ] && [ -n "$b" ] && echo "$a $b $HZ 10" >"$d/surfaceflinger.txt" # ticks before, after, ticks per second, seconds
  sh_ 'dumpsys SurfaceFlinger' >"$d/sf-dump.txt"
  adb -s "$S" exec-out screencap -p </dev/null >"$d/screen.png"
  ok=1; wait_for '^DONE' $((SECS + 60)) || ok=0
  adb -s "$S" pull "$r/." "$d" </dev/null >/dev/null
  sed -i 's/, battery current.*/, battery: not valid, the phone is on USB power/' "$d/results.txt"
  grep -q "^driver sha256 $SUM" "$d/results.txt" || refuse "the app loaded another driver"
  [ $ok = 1 ] || { adb -s "$S" logcat -d -t 2000 </dev/null >"$d/logcat.txt"; exit 1; }
  grep -E 'PASS|FAIL|WRONG|child: target|exit' "$d/results.txt" || true
  sleep 5
done; done
python3 -I "$HERE/report.py" "$out"
}
FPS=${FPS:-60 120}; MODES=${MODES:-cpuwait fence copy copyu}
run_driver "$DRV" "$FPS" "$OUT/1"
if [ -n "$DRV2" ]; then
  need=$(($(wc -w <<<"$MODES") * (SECS + 20) + 30)) # measured part, start and pull of each mode, then the cleanup
  if [ $((SECONDS + need)) -gt "${LIMIT:-690}" ]; then echo "SKIPPED the second driver: $SECONDS s used, it needs $need s"
  else run_driver "$DRV2" "${FPS##* }" "$OUT/2"; fi
fi
