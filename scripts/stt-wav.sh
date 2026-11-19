#!/usr/bin/env bash
# Prueba una grabación con el oído de Ivy, en el emulador o en un teléfono.
# uso: scripts/stt-wav.sh grabacion.wav [moonshine|kroko]
set -euo pipefail
adb=${ADB:-adb}
pkg=com.ivy.launcher
file=${1:?falta el wav}
ear=${2:-}
name=$(basename "$file")

"$adb" push "$file" /data/local/tmp/ >/dev/null
"$adb" shell run-as "$pkg" cp "/data/local/tmp/$name" "files/$name"
"$adb" shell am force-stop "$pkg"
"$adb" shell am start -n "$pkg/com.nexus.voice.MainActivity" \
  --es sttwav "/data/data/$pkg/files/$name" ${ear:+--es ear "$ear"} >/dev/null
sleep 12
"$adb" shell run-as "$pkg" grep -a -E "wav:" files/logs/ivy.log | tail -3
