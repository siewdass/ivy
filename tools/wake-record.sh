#!/bin/zsh
# Graba 15 s del micrófono por defecto en /tmp/wake-test.wav.
# Se lanza desde Terminal.app porque los procesos sin firma reciben ceros.
cd /tmp
say -v Monica "Grabando. Di nexia cuatro veces, separado."
ffmpeg -hide_banner -loglevel error -f avfoundation -i ":0" -ar 16000 -ac 1 -t 15 -y /tmp/wake-test.wav
echo done > /tmp/wake-record.done
