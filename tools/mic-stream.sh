#!/bin/zsh
# Manda el micrófono del Mac al detector que corre en el emulador (adb forward tcp:9999).
# Se lanza desde Terminal.app porque los procesos sin firma reciben ceros.
cd "$(dirname "$0")/.."
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export PATH=$ANDROID_HOME/platform-tools:$PATH
adb forward tcp:9999 tcp:9999
echo "micro -> emulador, cierra esta ventana para parar"
ffmpeg -hide_banner -loglevel error -f avfoundation -i ":0" -ar 16000 -ac 1 -f s16le tcp://127.0.0.1:9999
