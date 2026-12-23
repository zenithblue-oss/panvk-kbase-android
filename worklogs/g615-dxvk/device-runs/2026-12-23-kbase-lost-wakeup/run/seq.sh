#!/usr/bin/env bash
# seq.sh <serial> : one phone slot of at most 25 minutes. 1. kw 5 (D3D11 default: base fix fix2 fix2 fix base),
# 2. wait-latency from the shell on base fix2 fix2 base, 3. kw 6 (D3D12 egl) if it still fits. ALLOW_FG as in run.sh.
# ONLY=wl runs step 2 alone: nothing goes into PanPlay. ONLY=kw runs kw 5 and kw 6, then cleanup.py removes the test drivers.
# An idle PanPlay is force-stopped first (idle-stop.sh, up to 3 times if it restarts); one in use ends the script with nothing touched.
set -u
S=${1:?serial}; D=$(cd "$(dirname "$0")" && pwd); P=dev.zenithblue.panvklauncher; T=/data/local/tmp/kw-wl
sh_() { rtk proxy adb -s "$S" shell "$1" </dev/null | tr -d '\r'; }
st() { sh_ 'echo $(dumpsys thermalservice | grep -m1 "Thermal Status" | grep -oE "[0-9]+$") $(dumpsys battery | grep -m1 temperature: | grep -oE "[0-9]+")'; }
el() { echo $((SECONDS / 60)):$(printf %02d $((SECONDS % 60))); }
cool() { sleep 45; for _ in $(seq 12); do read -r t b <<<"$(st)"; [ "$t" = 0 ] && [ "$b" -le $((BASE + 40)) ] && return 0; sleep 15; done; echo "still hot: thermal=$t temp=$b (start $BASE)"; return 1; }

PID=$(sh_ "pidof $P")
echo "== $(date +%T) PanPlay before the slot: pid=${PID:-none} $(sh_ "ps -A -o PID,STIME,NAME | grep $P | tr '\n' ';'; dumpsys activity processes $P | grep -m4 -E 'curProcState|hostingType|lastActivityTime|adj=' | tr -s ' \n' ' '")"
for _ in 1 2 3; do
  "$D/idle-stop.sh" "$S" || { echo "STOP: PanPlay is in use; the test was not started"; exit 7; }
  sleep 4; [ -z "$(sh_ "pidof $P")" ] && break
  echo "PanPlay restarted by itself"
done
read -r _ BASE <<<"$(st)"; echo "start battery temperature $BASE (0.1 C)"

mkdir -p "$D/runs"; USED=; L=$D/runs/drivers-$(date +%Y%m%d-%H%M%S).json
finish() {
  trap "" INT TERM
  sh_ "rm -rf $T; rm -f /data/local/tmp/kbase-wake-base.so /data/local/tmp/kbase-wake-fix.so /data/local/tmp/kbase-wake-fix2.so /data/local/tmp/panplay-timing-kw.json"
  [ -n "$USED" ] && { echo "== $(date +%T) cleanup at $(el)"; "$D/cleanup.py" "$S" delete "$L"; echo "cleanup rc=$?"; }
  echo "== $(date +%T) FREE after $(el), rc=$1, PanPlay now: pid=$(sh_ "pidof $P")"; exit "$1"; }
trap 'finish 130' INT TERM

if [ "${ONLY:-}" != wl ]; then
"$D/cleanup.py" "$S" list "$L" || finish 8 # nothing is installed yet
echo "== $(date +%T) kw 5"; USED=1; timeout -s INT 720 "$D/run.sh" "$S" kw 5 || finish 1
cool || finish 4
fi

if [ "${ONLY:-}" != kw ]; then
echo "== $(date +%T) wait-latency at $(el)"; "$D/run.sh" --check "$S" kw 5 || finish 3
O=$D/runs/$(date +%Y%m%d-%H%M%S)-wait-latency; mkdir -p "$O"
sh_ "mkdir -p $T"
for f in wait-latency base.so fix2.so; do
  rtk proxy adb -s "$S" push "$D/../out/$f" "$T/$f" </dev/null >/dev/null || finish 3
  [ "$(sh_ "sha256sum $T/$f" | cut -c1-64)" = "$(sha256sum <"$D/../out/$f" | cut -c1-64)" ] || { echo "$f differs"; finish 3; }
done
sh_ "chmod 755 $T/wait-latency"; n=0
for d in base fix2 fix2 base; do n=$((n + 1))
  echo "-- $n $d" | tee -a "$O/wait-latency.txt"
  sh_ "cd $T && PT_WL_MS=5000 timeout 60 ./wait-latency $T/$d.so 2>&1; echo rc=\$?" | tee -a "$O/wait-latency.txt"; sleep 5
done
echo "$O"
fi

if [ "${ONLY:-}" = wl ]; then :; elif [ $SECONDS -lt 760 ]; then [ "${ONLY:-}" = kw ] || cool || finish 4; echo "== $(date +%T) kw 6 at $(el)"; timeout -s INT $((1230 - SECONDS)) "$D/run.sh" "$S" kw 6 || finish 1
else echo "kw 6 skipped, $(el) used"; fi
finish 0
