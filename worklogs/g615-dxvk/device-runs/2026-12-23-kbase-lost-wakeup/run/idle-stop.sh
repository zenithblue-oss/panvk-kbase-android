#!/usr/bin/env bash
# idle-stop.sh <serial>: force-stop PanPlay only if it is a cached process (state 16 to 19), not in front, with no Wine or game process.
# The checks and the stop are one command on the phone. exit 0 = not running or stopped, 8 = in use, not touched.
S=${1:?serial}
rtk proxy adb -s "$S" shell 'P=dev.zenithblue.panvklauncher
p=$(pidof $P); [ -n "$p" ] || { echo "IDLE: PanPlay is not running"; exit; }
st=$(dumpsys activity processes $P | grep -oE "curProcState=[0-9]+" | cut -d= -f2 | tr "\n" " ")
fg=$(dumpsys activity activities | grep -E "topResumedActivity|ResumedActivity:" | tr -s " " | tr "\n" ";")
u=$(ps -A -o USER,NAME | grep " $P\$" | head -1 | cut -d" " -f1)
w=$(ps -A -o NAME | grep -iE "\.exe\$|wineserver|winedevice"; ps -A -o USER,NAME,ARGS | grep "^$u " | grep -iE "\.exe|wine|box64")
no() { echo "IN USE, not stopped: $1 (pid $p, state $st)"; exit; }
[ -n "$st" ] && [ -n "$fg" ] && [ -n "$u" ] || no "state cannot be read"
for s in $st; do [ $s -ge 16 ] && [ $s -le 19 ] || no "process state $s is not cached"; done
case "$fg" in *$P/*) no "it is the foreground app";; esac
[ -z "$w" ] || no "Wine or a game runs: $w"
am force-stop $P; echo "STOPPED idle PanPlay (pid $p, state $st)"' </dev/null | tr -d '\r' | tee /dev/stderr | grep -qE '^(IDLE|STOPPED)' || exit 8
