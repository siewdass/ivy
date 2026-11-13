#!/bin/zsh
# Levanta el emulador listo para hablar: boot, micrófono virtual, APK, detector
# por TCP y micro del Mac en primer plano.
# Se lanza desde Terminal.app: los procesos sin firma reciben micrófono en ceros.
cd "$(dirname "$0")/.."
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export PATH=$ANDROID_HOME/platform-tools:$PATH

echo "arrancando emulador…"
"$ANDROID_HOME/emulator/emulator" -avd nexus -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect -allow-host-audio -grpc 8554 2>&1 | tee /tmp/emulator-mic.log &

until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 3; done
echo "boot listo, activando micrófono virtual"
grpcurl -plaintext -import-path "$ANDROID_HOME/emulator/lib" \
  -proto emulator_controller.proto -d '{"realAudioEnabled":true}' localhost:8554 \
  android.emulation.control.EmulatorController/setMicrophoneState >/dev/null

echo "instalando APK"
adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
adb shell am force-stop com.nexus.voice
adb shell am start -n com.nexus.voice/.MainActivity -e tcp 1 >/dev/null

sleep 4
adb forward tcp:9999 tcp:9999
echo "micrófono del Mac -> emulador. Ctrl-C para parar el audio."
ffmpeg -hide_banner -loglevel error -f avfoundation -i ":0" -ar 16000 -ac 1 \
  -f s16le tcp://127.0.0.1:9999
