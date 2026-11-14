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
    private var track: AudioTrack? = null
    @Volatile private var cancelled = false
    private val dir: File get() = File(context.filesDir, "piper")

    fun load() {
        worker.execute {
            val started = System.currentTimeMillis()
            try {
                copyAssets()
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
                ready = true
                onLine("voz propia lista en ${System.currentTimeMillis() - started} ms")
            } catch (t: Throwable) {
                onLine("voz propia falló: ${t.message}")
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
        // shortcut: síntesis completa antes de reproducir; el callback JNI de
        // sherpa exige Integer y la lambda de Kotlin no lo expone. Con RTF ~0.02
        // la espera es de décimas y evita un crash.
        val audio = tts.generate(text)
        if (!cancelled) {
            out.play()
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

    private fun copyAssets() {
        val model = File(dir, "model.int8.onnx")
        val tokens = File(dir, "tokens.txt")
        val espeak = File(dir, "espeak-ng-data")
        if (model.exists() && tokens.exists() && espeak.isDirectory) return
        dir.mkdirs()
        copyAssetFile("piper/model.int8.onnx", model)
        copyAssetFile("piper/tokens.txt", tokens)
        copyAssetDir("piper/espeak-ng-data", espeak)
    }

    private fun copyAssetFile(name: String, target: File) {
        context.assets.open(name).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
    }

    private fun copyAssetDir(name: String, target: File) {
        val children = context.assets.list(name).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            copyAssetFile(name, target)
            return
        }
        target.mkdirs()
        for (child in children) copyAssetDir("$name/$child", File(target, child))
    }
}
