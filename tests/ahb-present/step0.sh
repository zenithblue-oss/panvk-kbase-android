#!/usr/bin/env bash
# step0.sh <serial> <shortcut name or id> <result dir>: how much of a real game's frame does PanPlay's CPU copying take?
# Starts the game through PanPlay's game loop, the only way that turns PANPLAY_XTIMING on. WARMUP (default 180 s, counted from
# the first frame) is the time to reach gameplay, then MEASURE (default 120 s) is measured while playing.
# PanPlay hides its touch controls during a loop: use a gamepad, mouse or keyboard.
# THE GAME IS STOPPED AT THE END WITHOUT SAVING. Do not use a save that matters.
set -euo pipefail
S=${1:?serial}; GAME=${2:?shortcut}; OUT=${3:?result dir}; W=${WARMUP:-180}; M=${MEASURE:-120}
P=dev.zenithblue.panvklauncher; G=/sdcard/Android/data/$P/files/gameloop; CFG=/data/local/tmp/panplay-copyshare.json
HERE=$(cd "$(dirname "$0")" && pwd)
sh_() { adb -s "$S" shell "$1" </dev/null | tr -d '\r'; }
refuse() { echo "REFUSE: $*"; exit 3; }
L=/var/tmp/panvk/test-$S.lock
if [ -f "$L" ]; then exec 9<"$L"; flock -n 9 || refuse "another session holds $L"; fi
WINE=$(sh_ 'ps -A -o NAME' | grep -iE '\.exe$|wineserver' || true); [ -z "$WINE" ] || refuse "a game is running"

mkdir -p "$OUT"
python3 -I - "$GAME" "$W" "$M" >"$OUT/config.json" <<'E'
import json, sys
print(json.dumps({"warmupSec": int(sys.argv[2]), "measureSec": int(sys.argv[3]), "tailSec": 2, "startTimeoutSec": 300, "fpsLogMs": 1000,
  "envSets": {"copyshare": {"note": "CPU copy share", "env": {"PANPLAY_XTIMING": "1", "MESA_VK_X11_SW_TIMING": "1"}}},
  "tasks": {"game": {"title": "user game", "shortcut": sys.argv[1]}},
  "scenarios": {"1": {"name": "copyshare", "tasks": ["game"], "envSets": ["copyshare"]}}}, indent=1))
E
adb -s "$S" push "$OUT/config.json" $CFG </dev/null >/dev/null; sh_ "chmod 644 $CFG"
OLD=$(sh_ "ls $G 2>/dev/null" | sort)
adb -s "$S" logcat -v threadtime -T 1 MESA:I '*:S' </dev/null >"$OUT/logcat-host.txt" 2>/dev/null 9>&- & LC=$!
trap 'kill $LC 2>/dev/null || true' EXIT
sh_ "am start -a com.google.intent.action.TEST_LOOP -n $P/.MainActivity --ei scenario 1 --es gameloop_config $CFG"
echo "Reach gameplay within $W s of the first picture, then play normally for $M s."
RUN=; t=0
while :; do
  sleep 5; t=$((t + 5))
  [ -n "$RUN" ] || RUN=$(comm -13 <(echo "$OLD") <(sh_ "ls $G 2>/dev/null" | sort) | grep -E '^2[0-9]{7}-[0-9]{6}-s1$' | head -1 || true)
  if [ -n "$RUN" ] && sh_ "cat $G/$RUN/harness.log" | grep 'done: ok='; then break; fi
  [ $t -lt $((W + M + 420)) ] || { echo "timeout"; break; }
done
[ -n "$RUN" ] || { echo "PanPlay wrote no new run"; exit 1; }
adb -s "$S" pull "$G/$RUN" "$OUT/" </dev/null >/dev/null
python3 -I "$HERE/copyshare.py" "$OUT/$RUN"
