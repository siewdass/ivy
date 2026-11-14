# Needle como router: procesos y medidas

Documento de trabajo. Compara el router actual (Gemma 3 270M) con Needle 2 y 3, y
mide el embudo completo de voz con Whistle. Todas las cifras salen de este Mac
(arm64), no del teléfono.

## Proceso 1 — router local de texto

Entrada: una frase transcrita. Salida: una llamada de herramienta o nada.

```
texto
  └─ Needle 2 (45M, 14 MB, 2 bits) o Gemma 270M
       ├─ open_app(name)        abre una app instalada
       ├─ flashlight(on)        linterna
       ├─ take_photo()          cámara
       └─ [] (vacío)            no es local → se escala a DeepSeek vía backend Go
```

El vacío es la señal de escalado: con Needle no hace falta una herramienta
`cloud`, y tratarlo así sube el acierto de 9/18 a 16/18.

Medido con las 18 frases de `training/eval.py`:

| modelo | peso | acierto | latencia media |
|---|---|---|---|
| Gemma 3 270M tuned (Q8) | 286 MB | 17/18 | 0.5-0.8 s |
| Needle 2 (45M, 2 bits) | 14 MB | 16/18 | 29 ms |
| Needle 3 (121M) | 33.7 MB | 14/18 | 26 ms |

Con 18 frases el margen es ruido, así que también se midió una muestra aleatoria
de 300 casos de `training/dataset.jsonl` (distribución real de comandos):

| modelo | español | inglés | cloud (escalar) | linterna | abrir app | foto | latencia |
|---|---|---|---|---|---|---|---|
| Needle 2 | 88% | 91% | 85% | 97% | 88% | 91% | 27 ms |
| Needle 3 | 71% | 83% | 51% | 100% | 87% | 88% | 23 ms |

Needle 3 falla sobre todo en `cloud`: sólo escala bien la mitad de las veces, e
inventa una llamada en el resto (encender la linterna cuando preguntas "cómo se
dice gracias"). Como el escalado es la puerta a DeepSeek, ese 51% lo descalifica.
Needle 2 gana con 14 MB y sin haber visto este dataset. Gemma no entra en la
comparación: entrenó con él, así que su puntaje sería tramposo.

Fallos compartidos: `"quiero ver mis fotos"` se rutea a `take_photo` en los tres.
Propio de Needle 2: `"oye nexus lanza spotify"` devuelve `name: "Lanza Spotify"`
(mete el verbo en el argumento). Propios de Needle 3: `"mándale un whatsapp a
Juan"` → `open_app(Juan)` y `"cómo se dice gracias"` → linterna encendida.

## Proceso 2 — voz completa

```
micrófono (AudioRecord 16 kHz)
  └─ wake word (ivy.tflite + mel + embedding)      ya funciona
       └─ Whistle (16.9 MB, 7 idiomas)             voz → texto
            └─ Needle 2                            texto → herramienta
                 ├─ herramienta local              se ejecuta y responde con frase fija
                 └─ [] → backend Go → DeepSeek     respuesta hablada por TTS
```

Needle y Whistle comparten motor, así que en Android es una sola librería
(`libcactus.a`) más dos pesos `.cact`.

Medido con audio sintético (`say` + `afconvert`) de las mismas 18 frases:

| modo de idioma | transcripción exacta | ruta correcta | STT | router |
|---|---|---|---|---|
| automático | 0/18 | 11/18 | 36 ms | 27 ms |
| forzado al real | 1/18 | 13/18 | 36 ms | 28 ms |

El detector de idioma de Whistle etiqueta el español como inglés en todos los
casos, y ahí se rompe la transcripción. Forzando `language="es"` mejora, pero
sigue dañando las palabras clave:

```
"prende la linterna"   → "Prend Law Internet"      (linterna → Internet)
"quédate con el flash" → "Kita Elflesh"
"abre whatsapp"        → "Ader WhatsApp"
```

Inglés sale limpio: `"Open the camera app"`, `"What's the weather in Madrid"`.
Ojo: son voces TTS de macOS, no voz real; sirve para comparar, no para decidir.

## Cómo se integra en Android

```
libcactus.a   2.8 MB   estática, solo arm64 (el emulador x86_64 no la puede correr)
cactus.h               API C: load(weigths) · init(system, tools_json) ·
                       complete(text|pcm) · transcribe · stream_transcribe · describe
needle3.cact  33.7 MB  o needle2.cact 14 MB
whistle.cact  16.9 MB
```

`cactus_complete` acepta PCM directo, así que "hablar → herramienta" puede ser
una sola llamada al motor. `cactus_describe` cubre las fotos.

Efecto en el APK: fuera `libnexus_llama.so` (6.7 MB) y el GGUF de 286 MB; entra
`libcactus.a` (~2 MB enlazada) y la descarga del primer arranque baja a 14-34 MB.

## Qué mejorar, por orden

1. **Idioma del STT.** Forzar el idioma (ajuste del wizard o detección propia)
   antes de seguir midiendo; el auto-detect de Whistle no sirve para español.
2. **Sesgo de vocabulario.** Pasar `keywords` con nombres de apps instaladas y
   palabras de intención (`linterna`, `foto`, `alarma`) para reducir los sustos
   tipo `linterna → Internet`.
3. **Fine-tune de Whistle en español.** Tiene `whistle finetune` con LoRA sobre
   clips propios; hacen falta grabaciones reales, no TTS.
4. **Normalizar argumentos del router.** Quitar verbos y artículos de
   `open_app(name)` y comparar contra la lista de apps instaladas.
5. **Comparar contra whisper.cpp** si el fine-tune no llega: base Q5 son ~60 MB
   y ya se compila con el mismo NDK.
6. **Probar en el teléfono.** El motor es arm64; estas cifras no dicen nada del
   rendimiento real ni de la calidad con tu voz.

## Reproducir

```sh
# router de texto (llama.cpp para Gemma)
python3 training/eval.py models/router-tuned-q8.gguf

# router Needle 2 (paquete legacy cactus-needle<4)
DO_NOT_TRACK=1 .venv/bin/python training/eval_router_needle.py

# router Needle 3: paquete nuevo cactus-compute, misma lista de frases

# voz completa (macOS: say + afconvert)
LANG_MODE=oracle .venv/bin/python training/eval_voice_needle.py
LANG_MODE=auto   .venv/bin/python training/eval_voice_needle.py
```
