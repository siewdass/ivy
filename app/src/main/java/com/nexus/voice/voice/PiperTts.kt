package com.nexus.voice.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.Executors

/**
 * Voz propia: piper int8 en español con sherpa-onnx. Los assets se copian a
 * filesDir la primera vez porque espeak-ng necesita rutas reales, no el APK.
 */
class PiperTts(private val context: Context) {

    @Volatile
    var ready = false
        private set

    var onLine: (String) -> Unit = {}

    private val worker = Executors.newSingleThreadExecutor()
    private var engine: OfflineTts? = null
    /** Frases fijas ya sintetizadas: las respuestas de herramientas suenan al instante. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()
    private var track: AudioTrack? = null
    @Volatile private var cancelled = false
    private val dir: File get() = File(context.filesDir, if (mujer) "tts-mujer" else "tts")
    @Volatile private var mujer = true
    @Volatile var loading = false
        private set

    fun load(mujer: Boolean) {
        this.mujer = mujer
        cancelled = false
        loading = true
        cache.clear()
        worker.execute {
            val started = System.currentTimeMillis()
            try {
                if (!File(dir, "model.int8.onnx").exists()) {
                    onLine("voz no descargada (${if (mujer) "mujer" else "hombre"})")
                    return@execute
                }
                engine = OfflineTts(
                    assetManager = null,
                    config = OfflineTtsConfig(
                        model = OfflineTtsModelConfig(
                            vits = OfflineTtsVitsModelConfig(
                                model = File(dir, "model.int8.onnx").absolutePath,
                                tokens = File(dir, "tokens.txt").absolutePath,
                                dataDir = File(dir, "espeak-ng-data").absolutePath,
                            ),
                            numThreads = 2,
                        ),
                        maxNumSentences = 1,
                    ),
                )
                engine?.generate("hola")   // calienta la primera inferencia
                ready = true
                onLine("voz propia lista en ${System.currentTimeMillis() - started} ms")
                warmFixedPhrases()
            } catch (t: Throwable) {
                onLine("voz propia falló: ${t.message}")
            } finally {
                loading = false
            }
        }
    }

    /** Devuelve false si todavía no está lista (se usa TTS del sistema). */
    fun speak(text: String, onDone: () -> Unit): Boolean {
        val tts = engine ?: return false
        cancelled = false
        com.nexus.voice.local.AgentSpeech.active = true
        worker.execute {
            try {
                play(tts, text)
            } catch (t: Throwable) {
                onLine("voz propia falló al hablar: ${t.message}")
            } finally {
                com.nexus.voice.local.AgentSpeech.active = false
                onDone()
            }
        }
        return true
    }

    /** Sintetiza una vez las respuestas fijas más comunes. */
    private fun warmFixedPhrases() {
        val tts = engine ?: return
        val phrases = listOf(
            "linterna encendida", "linterna apagada", "cámara lista, toca el disparador",
            "rotación automática encendida", "rotación automática apagada",
            "mensaje enviado", "listo", "no te escuché", "brillo automático encendido",
            "brillo automático apagado",
        )
        for (p in phrases) {
            if (cancelled) return
            runCatching { cache[p] = tts.generate(p).samples }
        }
        onLine("frases fijas listas (${cache.size})")
    }

    /** Trozos cortos: la primera palabra suena antes de sintetizar el resto. */
    private fun chunks(text: String): List<String> {
        val words = text.split(" ").filter { it.isNotBlank() }
        if (words.size <= 10) return listOf(text)
        val out = mutableListOf<String>()
        var current = StringBuilder()
        for (w in words) {
            current.append(w).append(' ')
            val longEnough = current.length > 48 || w.endsWith(",") || w.endsWith(".") ||
                w.endsWith("?") || w.endsWith("!")
            if (longEnough && current.trim().split(" ").size >= 4) {
                out.add(current.toString().trim())
                current = StringBuilder()
            }
        }
        if (current.isNotBlank()) out.add(current.toString().trim())
        return out
    }

    private fun play(tts: OfflineTts, text: String) {
        val rate = tts.sampleRate()
        val out = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(rate / 5 * 4) // 200 ms de margen
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = out
        out.play()
        cache[text.trim()]?.let { samples ->
            onLine("primer audio en 0 ms (caché)")
            out.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            out.stop()
            out.release()
            track = null
            return
        }
        val started = System.currentTimeMillis()
        var first = true
        for (piece in chunks(text)) {
            if (cancelled) break
            // shortcut: el callback JNI pide Integer y la lambda de Kotlin no lo
            // expone, así que se trocea el texto en vez de usar streaming nativo.
            val audio = tts.generate(piece)
            if (first) {
                onLine("primer audio en ${System.currentTimeMillis() - started} ms")
                first = false
            }
            out.write(audio.samples, 0, audio.samples.size, AudioTrack.WRITE_BLOCKING)
        }
        out.stop()
        out.release()
        track = null
    }

    fun stop() {
        cancelled = true
        track?.let {
            runCatching { it.pause(); it.flush(); it.release() }
        }
        track = null
    }

    fun close() {
        stop()
        engine?.release()
        engine = null
        ready = false
        worker.shutdown()
    }

    /** Banco de pruebas: se encola detrás de la carga del modelo. */
    fun bench(phrases: List<String>, onResult: (List<String>) -> Unit) {
        worker.execute { onResult(runBench(phrases)) }
    }

    private fun runBench(phrases: List<String>): List<String> {
        val tts = engine ?: return listOf("voz propia no cargada")
        val out = mutableListOf<String>()
        out.add("sr ${tts.sampleRate()} Hz · ${tts.numSpeakers()} hablante(s)")
        for (text in phrases) {
            val t0 = System.nanoTime()
            val audio = tts.generate(text)
            val elapsed = (System.nanoTime() - t0) / 1e9
            val dur = audio.samples.size.toDouble() / audio.sampleRate
            val rtf = elapsed / dur
            out.add(
                "%d caracteres · synth %.2f s · audio %.2f s · RTF %.2f · %.0fx tiempo real"
                    .format(text.length, elapsed, dur, rtf, dur / elapsed),
            )
        }
        return out
    }

}
