#!/bin/zsh
# Graba 5 s del micrófono por defecto y deja el nivel en /tmp/mic-test.log.
# Se lanza desde Terminal.app porque los procesos sin firma reciben ceros.
cd /tmp
say -v Monica "Grabando, habla ahora" 
ffmpeg -hide_banner -loglevel error -f avfoundation -i ":0" -t 5 -y mic-test.wav
VOL=$(ffmpeg -hide_banner -i /tmp/mic-test.wav -af volumedetect -f null - 2>&1 | grep mean_volume)
echo "$VOL" > /tmp/mic-test.log
echo "$VOL"
if echo "$VOL" | grep -q -- "-91.0"; then
  echo "SILENCIO DIGITAL: macOS está bloqueando el micrófono para esta app (Terminal)."
  echo "Ajustes -> Privacidad y seguridad -> Micrófono -> activa Terminal."
else
  echo "MICRÓFONO OK"
fi
