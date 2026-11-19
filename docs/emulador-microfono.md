# Micrófono en el emulador

El wake word solo funciona en el emulador si se cumplen las tres cosas:

1. **Arrancar con `-allow-host-audio`.** Sin ese flag el emulador entrega la
   entrada en cero aunque haya permiso.
   ```
   cd ~/.android-sdk/emulator && ./emulator -avd nexus -allow-host-audio
   ```
2. **Permiso de micrófono de macOS.** Si el log del emulador dice
   `coreaudio: Could not initialize record` o
   `Failed to create voice virtio-snd-mic0`, macOS está bloqueando el proceso.
   Se resetea con `tccutil reset Microphone` y se acepta el pedido al arrancar.
3. **Dispositivo de entrada correcto.** El emulador usa el micrófono por
   defecto de macOS. Ojo: el Mac mini no trae micrófono interno; su única
   entrada es la que se conecte (Bluetooth o USB). Si el auricular está
   apagado o fuera de la oreja, entrega silencio digital (−91 dB).

Cuando no hay micrófono usable, no hace falta: los wav se inyectan.

```
scripts/wake-wav.sh grabacion.wav      # puntaje del wake word
scripts/stt-wav.sh grabacion.wav kroko # texto del oído
```

También se puede transmitir audio en vivo al detector por TCP (sin tocar
CoreAudio): `adb forward tcp:9999 tcp:9999`, arrancar con `--es tcp 1` y
mandar PCM16 16 kHz mono a 127.0.0.1:9999.

Cómo saber que llega audio: `adb logcat | grep "mic pico"`. Un valor fijo en
32768 es entrada falsa; un valor bajo que sube al hablar es micrófono real.
`score max` en el log de la app sube de 0,5 cuando detecta "ivy".

Para probar solo el oído, sin micrófono:

```
scripts/stt-wav.sh grabacion.wav moonshine
scripts/stt-wav.sh grabacion.wav kroko
```
