package com.nexus.voice.voice

import ai.moonshine.voice.IvyModels
import ai.moonshine.voice.JNI
import ai.moonshine.voice.ModelSpec
import ai.moonshine.voice.Transcriber
import ai.moonshine.voice.TranscriptEvent
import ai.moonshine.voice.TranscriptEventListener
import android.content.Context
import com.nexus.voice.local.Downloads
import com.nexus.voice.local.MicBus
import java.io.File
import kotlin.math.abs

/**
 * Oído propio alternativo: Moonshine tiny streaming en español (34M, 32 MB,
 * MIT). No usa los eventos de streaming de la librería: cortamos la frase con
 * energía (igual que la compuerta del wake) y la transcribimos entera, que es
 * el camino que midió 150-280 ms por frase.
 */
class MoonshineStt(private val context: Context) : Ear {

    @Volatile
    override var ready = false
        private set

    var onLine: (String) -> Unit = {}
    var onLevel: (Float) -> Unit = {}

    private val arch = JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING
    private val dir = File(context.filesDir, "moonshine")
    private var engine: Transcriber? = null
    @Volatile
    private var listening = false
    @Volatile
    private var loading = false

    override fun ensureLoading() = load()

    /** Descarga (32 MB) y carga; idempotente. */
    @Synchronized
    fun load() {
        if (ready || loading) return
        loading = true
        Thread {
            val started = System.currentTimeMillis()
            try {
                val spec = ModelSpec.stt("es", arch, false)
                Downloads.State.current = "moonshine"
                val modelDir = IvyModels.ensure(context, spec, dir) { pct, file ->
                    Downloads.State.percent = (pct * 100).toInt().coerceIn(0, 100)
                    if (pct >= 0.999f) onLine("moonshine: $file listo")
                }
                Downloads.State.percent = -1
                Downloads.State.current = ""
                onLine("moonshine: modelos en ${System.currentTimeMillis() - started} ms")
                val t = Transcriber()
                t.loadFromFiles(modelDir.absolutePath, arch)
                engine = t
                ready = true
                onLine("moonshine listo en ${System.currentTimeMillis() - started} ms")
            } catch (t: Throwable) {
                Downloads.State.percent = -1
                Downloads.State.current = ""
                onLine("moonshine falló: ${t.message}")
            } finally {
                loading = false
            }
        }.start()
    }

    /**
     * Un turno: junta audio del MicBus desde que hay voz hasta 0,9 s de silencio
     * y transcribe. Los parciales se piden cada 1,2 s mientras la frase es corta.
     */
    override fun listen(onPartial: (String) -> Unit, onFinal: (String) -> Unit, onError: (String) -> Unit) {
        if (listening) return
        val t = engine ?: run { onError("oído no cargado"); return }
        listening = true
        Thread({
            val started = System.currentTimeMillis()
            val samples = FloatArray(16000 * 14)
            var len = 0
            var lastVoice = 0L
            var lastPartial = 0L
            var lastLevel = 0L
            try {
                while (listening && System.currentTimeMillis() - started < 14000) {
                    val frame = MicBus.take(200) ?: continue
                    if (len + frame.size > samples.size) break
                    for (i in 0 until frame.size) samples[len + i] = frame[i] / 32768f
                    len += frame.size

                    var peak = 0f
                    for (i in 0 until frame.size) {
                        val v = abs(frame[i] / 32768f)
                        if (v > peak) peak = v
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastLevel > 400) {
                        lastLevel = now
                        onLevel(peak)
                    }
                    if (peak >= 0.012f) lastVoice = now
                    if (lastVoice == 0L) {
                        // todavía no habló: se descarta lo anterior para no llenar el buffer
                        len = 0
                        continue
                    }
                    if (now - lastVoice > 900) break
                    if (now - lastPartial > 1200 && len < 16000 * 6) {
                        lastPartial = now
                        onPartial(text(t, samples, len))
                    }
                }
                onFinal(if (len == 0) "" else text(t, samples, len))
            } catch (e: Throwable) {
                onError("moonshine: ${e.message}")
            } finally {
                listening = false
            }
        }, "ivy-moon").start()
    }

    private fun text(t: Transcriber, samples: FloatArray, len: Int): String {
        // 0,4 s de silencio al final ayudan a cerrar la última palabra
        val tail = 6400
        val buf = FloatArray(len + tail)
        System.arraycopy(samples, 0, buf, 0, len)
        return runCatching {
            t.transcribeWithoutStreaming(buf, 16000).text().trim()
        }.getOrElse { "" }
    }

    override fun stop() {
        listening = false
    }

    fun close() {
        stop()
        engine?.close()
        engine = null
        ready = false
    }

    /** Transcribe un wav de cualquier ruta: sirve para probar con grabaciones reales. */
    fun transcribeFile(file: File, onResult: (String, Long) -> Unit) {
        Thread {
            val deadline = System.currentTimeMillis() + 60_000
            while (!ready && System.currentTimeMillis() < deadline) Thread.sleep(200)
            val t = engine ?: return@Thread onResult("moonshine no cargado", 0)
            val pcm = Wav.readFile(file) ?: return@Thread onResult("no pude leer el wav", 0)
            val started = System.currentTimeMillis()
            val text = runCatching {
                t.transcribeWithoutStreaming(pcm.second, pcm.first).text().trim()
            }.getOrElse { "error: ${it.message}" }
            onResult(text, System.currentTimeMillis() - started)
        }.start()
    }

    /** Reconoce los wav de prueba y devuelve texto y tiempos por frase. */
    fun bench(onResult: (List<String>) -> Unit) {
        Thread {
            val deadline = System.currentTimeMillis() + 180_000
            while (!ready && System.currentTimeMillis() < deadline) Thread.sleep(200)
            val t = engine
            if (t == null) {
                onResult(listOf("moonshine no cargado"))
                return@Thread
            }
            val out = mutableListOf<String>()
            for (i in 0 until 3) {
                val pcm = Wav.read(context, "stt-sample-$i.wav")
                if (pcm == null) {
                    out.add("no pude leer stt-sample-$i.wav")
                    continue
                }
                onLine("moonshine: wav $i (${pcm.second.size / pcm.first} s)")
                val started = System.currentTimeMillis()
                val heard = StringBuilder()
                val job = Thread {
                    try {
                        // frase completa de una vez: sin eventos de streaming
                        heard.append(t.transcribeWithoutStreaming(pcm.second, pcm.first).text())
                    } catch (e: Throwable) {
                        heard.append(" error: ").append(e.message)
                    }
                }.apply { name = "moon-bench"; start() }
                job.join(30_000)
                val stuck = if (job.isAlive) " [colgado]" else ""
                out.add("$i (${System.currentTimeMillis() - started} ms)$stuck: ${heard.toString().trim()}")
            }
            onLine("moonshine: banco terminado (${out.size})")
            onResult(out)
        }.start()
    }

    companion object {
        /** true si el modelo ya está descomprimido en el teléfono. */
        fun installed(context: Context): Boolean =
            File(context.filesDir, "moonshine").walkTopDown().any { it.name == "encoder.ort" }
    }
}
