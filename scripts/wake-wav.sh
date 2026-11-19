#!/usr/bin/env bash
# Puntúa un wav con el detector de wake word, sin micrófono.
# uso: scripts/wake-wav.sh grabacion.wav
set -euo pipefail
adb=${ADB:-adb}
pkg=com.ivy.launcher
file=${1:?falta el wav}
name=$(basename "$file")

"$adb" push "$file" /data/local/tmp/ >/dev/null
"$adb" shell run-as "$pkg" cp "/data/local/tmp/$name" "files/$name"
"$adb" shell am force-stop "$pkg"
"$adb" shell am start -n "$pkg/com.nexus.voice.MainActivity" \
  --es wav "/data/data/$pkg/files/$name" >/dev/null
sleep 8
"$adb" shell "run-as $pkg grep -a 'replay max' files/logs/ivy.log | tail -1"
