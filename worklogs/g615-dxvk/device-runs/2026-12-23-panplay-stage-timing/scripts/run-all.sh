#!/usr/bin/env bash
# run-all.sh <serial> : A B B A over scenarios 3 and 5 (A = GL upload, B = EGL), then the FEX pair. Stops on the first failure.
set -u
S=${1:?serial}; D=$(cd "$(dirname "$0")" && pwd)
st() { rtk proxy adb -s "$S" shell 'echo $(dumpsys thermalservice | grep -m1 "Thermal Status" | grep -oE "[0-9]+$") $(dumpsys battery | grep -m1 temperature: | grep -oE "[0-9]+")' </dev/null | tr -d '\r'; }
read -r _ BASE <<<"$(st)"; FIRST=1
cool() { # 90 s, then until thermal 0 and battery within 3 C of the start; gives up after 10 min
  sleep 90; for _ in $(seq 34); do read -r t b <<<"$(st)"; [ "$t" = 0 ] && [ "$b" -le $((BASE + 30)) ] && return 0; sleep 15; done
  echo "still hot: thermal=$t temp=$b (start $BASE)"; return 1; }
for step in default:3 default:5 egl:3 egl:5 egl:3 egl:5 default:3 default:5 egl:1; do
  [ $FIRST = 1 ] || cool || exit 4; FIRST=0
  echo "== $(date +%T) $S $step"; "$D/run.sh" "$S" "${step%:*}" "${step#*:}" || { echo "stopped at $step"; exit 1; }
done
"$D/parse.py" "$D"/runs/*-"$S"-*
