# Nexus Launcher — emulador

Todo lo que hay que preparar cada vez que se levanta el emulador. Sin esto el
micrófono llega en silencio y el teclado del Mac no escribe.

## 1. AVD (una sola vez)

`~/.android/avd/nexus.avd/config.ini`:

```
hw.keyboard=yes      # teclado del Mac llega al emulador
hw.audioInput=yes    # el emulador acepta entrada de audio
hw.ramSize=3072
```

## 2. Levantar todo (un comando)

```sh
open -a Terminal tools/emulator-up.sh
```

Hace, en orden: arranca el emulador, espera el boot, activa el micrófono
virtual, instala el APK, deja la app escuchando por TCP y manda el micrófono
del Mac por el socket. Ctrl-C corta el audio.

Tiene que correr desde Terminal.app: los procesos lanzados desde opencode
reciben micrófono en ceros por TCC.

## 3. Qué hace por dentro

Emulador:

```sh
"$ANDROID_HOME/emulator/emulator" -avd nexus -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect -allow-host-audio -grpc 8554
```

- `-allow-host-audio` — habilita la entrada de audio del host
- `-grpc 8554` — puerto de control sin token (permite automatizar el micrófono)

Micrófono virtual (nace apagado en cada arranque):

```sh
grpcurl -plaintext -import-path $ANDROID_HOME/emulator/lib \
  -proto emulator_controller.proto \
  -d '{"realAudioEnabled":true}' localhost:8554 \
  android.emulation.control.EmulatorController/setMicrophoneState
```

Comprobar con `getMicrophoneState` en vez de `setMicrophoneState` →
`{"realAudioEnabled": true}`. Es lo mismo que Extended Controls → Microphone →
"Virtual microphone uses host audio input".

Audio por TCP: el micrófono virtual entrega fragmentos y luego ceros, así que
el wake word nunca detecta. Por eso la app acepta PCM por socket:

```sh
adb shell am start -n com.nexus.voice/.MainActivity -e tcp 1
open -a Terminal tools/mic-stream.sh   # adb forward 9999 + ffmpeg del micro
```

## 5. Build e instalación

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
./gradlew --no-daemon assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am force-stop com.nexus.voice
```

## 6. Comandos sin voz

- Teclado: toca el campo `escribe un comando`, escribe con el teclado del Mac
  y Enter. (Necesita `hw.keyboard=yes`.)
- ADB:

```sh
adb shell am start -n com.nexus.voice/.MainActivity -e cmd '"abre settings"'
```

- Verificar el detector sin micrófono: reproducir un WAV por el puente.

```sh
adb forward tcp:9999 tcp:9999
ffmpeg -re -i /tmp/wake-test.wav -ar 16000 -ac 1 -f s16le tcp://127.0.0.1:9999
```

## 7. Wake word

`app/src/main/assets/wake.txt` contiene el nombre del `.tflite` a usar
(`ivy.tflite`). Para cambiar: deja el modelo en assets, edita `wake.txt`,
recompila. Los modelos deben ser openWakeWord v0.1 (entrada `[1,16,96]`).

## 8. Logs

```sh
adb logcat -s Nexus
```

Líneas útiles: `score max X` cada 3 s, `despertó (score X)`, `mic pico N`
(nivel del micrófono físico), `tcp conectado`.

## Problemas conocidos

- Micrófono virtual = silencio o fragmentos: usa el puente TCP.
- Emulador se cae con poca RAM: `hw.ramSize=3072`, cerrar otras apps.
- El STT (reconocedor de Android) **no** acepta el puente TCP: sigue usando el
  micrófono del emulador, así que en el emulador la voz no pasa a texto.
- El volumen de entrada del Mac afecta al puente: subirlo si los scores son
  bajos.
