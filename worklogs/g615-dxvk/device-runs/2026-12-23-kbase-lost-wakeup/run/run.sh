#!/usr/bin/env bash
# run.sh <serial> kw <scenario> : one PanPlay run with the test drivers from ../out.
# 1 = trace driver, D3D11 cube, default path, cached readback, 2 passes. 2 / 3 = base fix fix base, D3D11 cube, cached, default / egl.
# 4 = base fix fix base, D3D12, egl, uncached. 5 = base fix fix2 fix2 fix base, D3D11, default, cached. 6 = base fix2 fix2 base, D3D12, egl, cached. The drivers go into PanPlay's driver list as kbase-wake-*; the selected one stays.
# --check: preflight only, launches nothing. ALLOW_FG=<package>: also accept this foreground app.
# Writes to the device: one JSON and the test drivers in /data/local/tmp, plus what PanPlay itself writes. No settings change.
set -u
CHECK=0; [ "${1:-}" = --check ] && { CHECK=1; shift; }
S=${1:?serial}; V=${2:?default|egl}; SC=${3:?scenario}
case $(rtk proxy adb -s "$S" shell getprop ro.product.device </dev/null | tr -d '\r') in duchamp) ;; *) echo "REFUSE: serial $S is not the test device"; exit 2;; esac
case $V in kw) ;; *) echo "bad variant $V"; exit 2;; esac
case $SC in 1) PASSES=2; NEED=trace;; 2|3|4) PASSES=4; NEED="base fix";; 5) PASSES=6; NEED="base fix fix2";; 6) PASSES=4; NEED="base fix2";; *) echo "bad scenario $SC"; exit 2;; esac
D=$(cd "$(dirname "$0")" && pwd); P=dev.zenithblue.panvklauncher
G=/sdcard/Android/data/$P/files/gameloop; GPU=$G/panplay-timing-gpu.txt; CFG=/data/local/tmp/panplay-timing-$V.json
sh_() { rtk proxy adb -s "$S" shell "$1" </dev/null | tr -d '\r'; }
refuse() { echo "REFUSE: $*"; exit 3; }

exec 8>"$D/.$S.lock"; flock -n 8 || refuse "another timing run holds $S"
if [ -f /var/tmp/panvk/test-$S.lock ]; then exec 9</var/tmp/panvk/test-$S.lock; flock -n 9 || refuse "another session holds /var/tmp/panvk/test-$S.lock"; fi

state() { sh_ 'echo thermal=$(dumpsys thermalservice | grep -m1 "Thermal Status" | grep -oE "[0-9]+$") batt=$(dumpsys battery | grep -m1 " level:" | grep -oE "[0-9]+") temp=$(dumpsys battery | grep -m1 temperature: | grep -oE "[0-9]+")'; }
get() { sed -n "s/.*$1=\([0-9]*\).*/\1/p" <<<"$2"; }

[ "$(sh_ 'echo ok')" = ok ] || refuse "device not reachable"
ST=$(state); TH=$(get thermal "$ST"); BL=$(get batt "$ST")
[ -n "$TH" ] && [ -n "$BL" ] || refuse "cannot read thermal/battery ($ST)"
[ "$TH" = 0 ] || refuse "thermal status $TH"
[ "$BL" -ge 30 ] || refuse "battery $BL %"
sh_ 'dumpsys power' | grep -q 'mWakefulness=Awake' || refuse "screen is off"
sh_ 'dumpsys window' | grep -qE 'isKeyguardShowing=true|mDreamingLockscreen=true' && refuse "keyguard is showing"
FG=$(sh_ 'dumpsys activity activities | grep -m1 topResumedActivity' | grep -oE 'u[0-9]+ [^/]+' | cut -d' ' -f2)
HOME_=$(sh_ 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME' | tail -1 | cut -d/ -f1)
case $FG in dev.zenithblue.panvktest*) refuse "$FG is in the foreground";; "$HOME_"|"$P"|"${ALLOW_FG:-$P}") ;;
  *) refuse "foreground app is '$FG' (maybe a game); close it or set ALLOW_FG=$FG";; esac
W=$(sh_ 'ps -A -o NAME' | grep -iE '\.exe$|wineserver|winedevice' | sort -u | tr '\n' ' '); [ -z "$W" ] || refuse "Wine is running: $W"
BUSY=$(sh_ 'top -b -n 2 -d 1 -o PID,%CPU,ARGS' | awk '/PID/{n++} n>=2 && /dev\.zenithblue\.panvktest/ && $2+0>=5 {print $3"("$2"%)"}'); [ -z "$BUSY" ] || refuse "PanProbe is busy: $BUSY"
OTHER=$(sh_ 'ps -A -o ARGS' | grep -E 'fl12_[01]+_exec|sha256sum|/data/local/tmp/fl12/' | grep -v grep | head -3 | tr '\n' ';'); [ -z "$OTHER" ] || refuse "another job is on the device: $OTHER"
WAS=$(sh_ "pidof $P"); LAST=$(sh_ "ls -t $G | grep -m1 -E '^2[0-9]{7}-'")
if [ -n "$WAS" ] && [ -n "$LAST" ] && ! sh_ "tail -3 $G/$LAST/harness.log" | grep -q 'done: ok='; then refuse "PanPlay is running and its last loop $LAST has no end marker"; fi
APK=$(sh_ "pm path $P" | head -1 | cut -d: -f2); [ -n "$APK" ] || refuse "PanPlay is not installed"
BUILD=$(sh_ "dumpsys package $P" | grep -E 'versionName|versionCode|lastUpdateTime' | sed 's/ minSdk.*//' | tr -s ' \n' ' ')
DRV=$(sh_ "unzip -p $APK assets/bundled-driver.json" | grep -oE '"(id|driverVersion)": *"[^"]*"' | tr '\n' ' ')
echo "preflight ok: $S fg=$FG $ST panplay_was_running=${WAS:-no} |$BUILD| $DRV"
for d in $NEED; do [ -s "$D/../out/$d.so" ] || refuse "$d.so is not built"; done
[ $CHECK = 1 ] && exit 0
for d in $NEED; do # before the overlap checks start: they look for sha256sum
  H=$(sha256sum <"$D/../out/$d.so" | cut -c1-64); F=/data/local/tmp/kbase-wake-$d.so
  [ "$(sh_ "sha256sum $F 2>/dev/null" | cut -c1-64)" = "$H" ] || rtk proxy adb -s "$S" push "$D/../out/$d.so" "$F" </dev/null >/dev/null || refuse "push failed"
  sh_ "chmod 644 $F"; [ "$(sh_ "sha256sum $F" | cut -c1-64)" = "$H" ] || refuse "$F differs"
done

O=$D/runs/$(date +%Y%m%d-%H%M%S)-$S-$V-s$SC; mkdir -p "$O"
{ echo "serial=$S variant=$V scenario=$SC"; echo "panplay=$BUILD"; echo "bundled_driver=$DRV"; echo "panplay_was_running=${WAS:-no}"; echo "before $ST"; } >"$O/meta.txt"
rtk proxy adb -s "$S" push "$D/timing-$V.json" "$CFG" </dev/null >/dev/null || refuse "push failed"
sh_ "chmod 644 $CFG"
BEFORE=$(sh_ "ls $G")
rtk proxy adb -s "$S" logcat -v threadtime -T 1 MESA:I XTiming:I PanPlayGameLoop:I '*:S' </dev/null >"$O/logcat-host.txt" 2>/dev/null 8>&- 9>&- & LC=$!
stop_ours() { "$D/idle-stop.sh" "$S" || echo "PanPlay is left running"; }
trap 'pkill -P $LC 2>/dev/null; kill $LC 2>/dev/null' EXIT
trap 'echo interrupted; stop_ours; exit 130' INT TERM

sh_ "am start -a com.google.intent.action.TEST_LOOP -n $P/.MainActivity --ei scenario $SC --es gameloop_config $CFG" | tee -a "$O/meta.txt"
N=0; T0=$SECONDS; LIMIT=$((PASSES * 215 + 60)); RUN=; RC=1; CHECKED=
while :; do
  sleep 3; E=$((SECONDS - T0))
  if [ -z "$RUN" ]; then
    RUN=$(comm -13 <(sort <<<"$BEFORE") <(sh_ "ls $G" | sort) | grep -E "^2[0-9]{7}-[0-9]{6}-s$SC\$" | head -1)
    [ -z "$RUN" ] && [ $E -gt 60 ] && { echo "no new run directory after 60 s" | tee -a "$O/meta.txt"; stop_ours; break; }
    [ -z "$RUN" ] && continue
    echo "run=$RUN" | tee -a "$O/meta.txt"
  fi
  if [ -z "$CHECKED" ] && sh_ "cat $G/$RUN/results.json 2>/dev/null" | grep -q '"scenarioName"'; then
    CHECKED=1
    sh_ "cat $G/$RUN/results.json" | grep -q 'panplay-timing-' || { echo "override JSON was not used" | tee -a "$O/meta.txt"; stop_ours; break; }
  fi
  echo "$(sh_ 'date +%s') $(state) gpu=$(sh_ "stat -c %Y $GPU 2>/dev/null; cat $GPU 2>/dev/null" | tr '\n' ' ')" >>"$O/samples.txt"
  if [ $((N++ % 3)) = 0 ]; then
    # Thread CPU ticks of the game, wineserver and PanPlay, plus who else is on the device.
    SNAP=$(sh_ 'echo "@ $(date +%s.%N)"; dumpsys activity activities | grep -m1 topResumedActivity; ps -A -o ARGS | grep -E "fl12_[01]+_exec|sha256sum" | grep -v grep; ps -A -o PID,NAME | grep -E "\.exe$|wineserver|panvklauncher$" | while read p n; do echo "P $p $n"; cat /proc/$p/task/*/stat 2>/dev/null; done')
    echo "$SNAP" >>"$O/threads.txt"
    BAD=$(grep -E 'fl12_[01]+_exec|sha256sum' <<<"$SNAP" | grep -v '^P ' | head -1)
    grep -q "topResumedActivity.*$P/" <<<"$SNAP" || BAD="$BAD foreground changed: $(grep topResumed <<<"$SNAP")"
    if [ -n "$BAD" ] && ! sh_ "grep 'done: ok=' $G/$RUN/harness.log" | grep -q done; then echo "OVERLAP, discard this run: $BAD" | tee -a "$O/meta.txt"; stop_ours; RC=5; break; fi
  fi
  END=$(sh_ "grep -m1 'done: ok=' $G/$RUN/harness.log 2>/dev/null")
  if [ -n "$END" ]; then echo "$END" | tee -a "$O/meta.txt"; grep -q 'ok=true' <<<"$END" && RC=0; break; fi
  [ $E -gt $LIMIT ] && { echo "timeout after $E s" | tee -a "$O/meta.txt"; stop_ours; break; }
done
echo "after $(state) elapsed=$((SECONDS - T0))s" | tee -a "$O/meta.txt"
[ -n "$RUN" ] && rtk proxy adb -s "$S" pull "$G/$RUN" "$O/" </dev/null >/dev/null
"$D/check.py" "$O" "$D/../out" | tee -a "$O/meta.txt"; [ "${PIPESTATUS[0]}" = 0 ] || RC=6
echo "$O"
exit $RC
