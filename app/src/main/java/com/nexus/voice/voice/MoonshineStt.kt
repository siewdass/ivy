package com.nexus.voice.voice

import ai.moonshine.voice.IvyModels
import ai.moonshine.voice.JNI
import ai.moonshine.voice.ModelSpec
import ai.moonshine.voice.Transcriber
import ai.moonshine.voice.TranscriptEvent
import ai.moonshine.voice.TranscriptEventListener
import android.content.Context
import java.io.File

/**
 * Oído alternativo: Moonshine tiny streaming en español (34M, 32 MB, MIT).
 * Todo se mide en el banco; todavía no es el motor del turno de voz.
 */
class MoonshineStt(private val context: Context) {

    var onLine: (String) -> Unit = {}

    @Volatile
    var ready = false
        private set

    private val arch = JNI.MOONSHINE_MODEL_ARCH_TINY_STREAMING
    private val dir = File(context.filesDir, "moonshine")
    private var engine: Transcriber? = null
    @Volatile
    private var loading = false

    /** Descarga (32 MB) y carga; idempotente. */
    @Synchronized
    fun load() {
        if (ready || loading) return
        loading = true
        Thread {
            val started = System.currentTimeMillis()
            try {
                val spec = ModelSpec.stt("es", arch, false)
                val modelDir = IvyModels.ensure(context, spec, dir) { pct, file ->
                    if (pct >= 0.999f) onLine("moonshine: $file listo")
                }
                onLine("moonshine: modelos en ${System.currentTimeMillis() - started} ms")
                val t = Transcriber()
                t.loadFromFiles(modelDir.absolutePath, arch)
                engine = t
                ready = true
                onLine("moonshine listo en ${System.currentTimeMillis() - started} ms")
            } catch (t: Throwable) {
                onLine("moonshine falló: ${t.message}")
            } finally {
                loading = false
            }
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
                val heard = StringBuilder()
                val listener = object : TranscriptEventListener() {
                    override fun onLineTextChanged(event: TranscriptEvent.LineTextChanged) {
                        heard.setLength(0)
                        heard.append(event.line.text)
                    }

                    override fun onLineCompleted(event: TranscriptEvent.LineCompleted) {
                        heard.setLength(0)
                        heard.append(event.line.text)
                    }
                }
                val consumer = java.util.function.Consumer<TranscriptEvent> { e -> e.accept(listener) }
                val started = System.currentTimeMillis()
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
            // el camino en vivo: trozos de 100 ms, como los entrega el MicBus
            for (i in 0 until 3) {
                val pcm = Wav.read(context, "stt-sample-$i.wav") ?: continue
                val heard = StringBuilder()
                val listener = object : TranscriptEventListener() {
                    override fun onLineTextChanged(event: TranscriptEvent.LineTextChanged) {
                        heard.setLength(0)
                        heard.append(event.line.text)
                    }

                    override fun onLineCompleted(event: TranscriptEvent.LineCompleted) {
                        heard.setLength(0)
                        heard.append(event.line.text)
                    }
                }
                val consumer = java.util.function.Consumer<TranscriptEvent> { e -> e.accept(listener) }
                val started = System.currentTimeMillis()
                try {
                    t.addListener(consumer)
                    t.start()
                    var pos = 0
                    while (pos < pcm.second.size) {
                        val n = minOf(1600, pcm.second.size - pos)
                        t.addAudio(pcm.second.copyOfRange(pos, pos + n), n)
                        pos += n
                        Thread.sleep(20)
                    }
                    t.stop()
                    Thread.sleep(1200) // el cierre de línea llega después del último audio
                    t.removeListener(consumer)
                } catch (e: Throwable) {
                    heard.append(" error: ").append(e.message)
                }
                out.add("stream $i (${System.currentTimeMillis() - started} ms): ${heard.toString().trim()}")
            }
            onLine("moonshine: banco terminado (${out.size})")
            onResult(out)
        }.start()
    }

    fun close() {
        engine?.close()
        engine = null
        ready = false
    }
}
