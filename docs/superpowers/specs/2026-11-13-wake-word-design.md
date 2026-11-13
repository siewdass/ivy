# Nexus Launcher — Fase 0: detector de wake word

Fecha: 2026-11-13
Estado: pendiente de aprobación

## Intención

Asistente de voz en Android, sin pantalla de chat. El usuario dice una palabra de
activación, el agente escucha la consulta, la resuelve contra OpenRouter y responde
hablando. Esta fase construye sólo el detector de palabra de activación, aislado,
para probarlo en un teléfono real.

## Alcance de esta fase

Un módulo Android que escucha el micrófono en segundo plano y avisa cuando detecta
la palabra. Nada más.

- `WakeWordDetector`: recibe PCM16 16 kHz, ejecuta la cascada de tres modelos
  (melspectrograma → embedding → clasificador) y llama `onWake(score)`.
- `WakeWordService`: foreground service tipo `microphone`, `AudioRecord` 16 kHz
  mono, frames de 1280 muestras (80 ms), un solo hilo de inferencia.
- Palabra y umbral son datos, no código: `wakeword.tflite` + `threshold` + `label`
  en un archivo de configuración. Cambiar de palabra = cambiar un archivo.

Constantes heredadas del proyecto `nexus` analizado: 1280 muestras, 32 bins,
ventana de 76 frames, embedding 96, 16 features, entrada escalada ×10000,
normalización `raw/10 + 2`, umbral 0.51 con promedio de los últimos 10 scores,
debounce 3 s.

## Fuera de alcance (fases siguientes)

- STT, TTS, agente, herramientas, OpenRouter, streaming.
- Backend Go, sub-llaves, Play Billing, cuotas, revocación.
- El launcher (HOME intent), burbuja flotante.

## Decisiones

- Kotlin + LiteRT (tensorflow-lite) + XNNPack. Sin dependencias extra.
- Arquitectura de openWakeWord, no inventada: es la misma que usa el proyecto
  `nexus` y la que permite reutilizar modelos ya entrenados.
- Modelos: mel y embedding fijos (backbone compartido, Apache-2.0). El clasificador
  es intercambiable.
- Para probar se usa un clasificador preentrenado de openWakeWord. Es CC-BY-NC-SA,
  válido para desarrollo, **no** para distribución comercial.

## Pendiente de decidir antes de publicar

- Palabra final: entrenar propio (Colab, <1 h) o licencia comercial (Porcupine).
- Licencia del clasificador que se distribuya.

## Riesgos

- Sin SDK de Android instalado en la máquina: `adb`, `sdkmanager` y Android Studio
  no están. Hay JDK 17 y Gradle.
- El clasificador preentrenado puede no reconocer la voz del usuario; se mide con
  20 activaciones y una hora de silencio.
- Audio continuo a 16 kHz consume batería; el sistema puede matar el servicio si el
  usuario no desactiva la optimización de batería.
