#!/bin/bash
# Read-only health report of EX2 Home on a car, to keep before a release:  bash car-check.sh IP[:PORT] [seconds]
# Crashes and "not responding" reports survive a restart of the car; the kill list only covers the time since then.
set -euo pipefail
IP="${1:?usage: bash car-check.sh IP[:PORT] [seconds]}"; [[ "$IP" == *:* ]] || IP="$IP:5555"
MSYS_NO_PATHCONV=1 "${ADB:-adb}" -s "$IP" shell "T=$((${2:-30}))"'; N=com.ex2.launcher; P=$(pidof $N)
date "+%F %T"; dumpsys package $N 2>/dev/null | grep -m1 versionName
for t in data_app_crash data_app_anr system_app_crash system_app_anr; do echo "$t: $(dumpsys dropbox --print $t 2>/dev/null | grep -c "^Process: $N")"; done
echo "closed by the car:"; logcat -b events -d -v time | grep -E "am_(kill|crash|anr).*$N" | cut -c1-150 | tail -10
[ -n "$P" ] || { echo "EX2 Home is not running"; exit; }
echo running for $(ps -o ETIME= -p $P)
cpu() { cat /proc/$P/stat | sed "s/.*) //" | cut -d" " -f12,13; }
dumpsys gfxinfo $N reset >/dev/null 2>&1; set -- $(cpu); a=$(($1 + $2)); sleep $T; set -- $(cpu)
echo "CPU: $((($1 + $2 - a) / T)) % of one core over $T s"
dumpsys gfxinfo $N | grep -E "Total frames|Janky frames:"
dumpsys meminfo $N | grep -E "^ +TOTAL:|Native Heap:|Graphics:|Activities:"' </dev/null | tr -d '\r'
