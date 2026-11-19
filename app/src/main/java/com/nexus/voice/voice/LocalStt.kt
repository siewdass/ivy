package com.nexus.voice.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.util.concurrent.Executors

/**
 * Oído propio: zipformer español de sherpa-onnx, en streaming con resultados
 * parciales. Sustituye al SpeechRecognizer del sistema cuando está cargado.
 */
class LocalStt(private val context: Context) : Ear {

    @Volatile override var ready = false
        private set

    /** Nombres que conviene sesgar: apps instaladas, "ivy", etc. */
    var hotwords: () -> String = { "" }

    var onLine: (String) -> Unit = {}
    var onLevel: (Float) -> Unit = {}

    private val worker = Executors.newSingleThreadExecutor()
    private var rec: OnlineRecognizer? = null
    private val dir: File get() = File(context.filesDir, "stt")

    @Volatile private var listening = false

    private var loading = false

    override fun ensureLoading() = load()

    /** Idempotente: si ya está cargado o cargando, no hace nada. */
    @Synchronized
    fun load() {
        if (ready || loading) return
        loading = true
        worker.execute {
            val t0 = System.currentTimeMillis()
            try {
                if (!File(dir, "encoder.onnx").exists()) {
                    onLine("oído no descargado")
                    return@execute
                }
                rec = OnlineRecognizer(
                    assetManager = null,
                    config = OnlineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                        modelConfig = OnlineModelConfig(
                            transducer = OnlineTransducerModelConfig(
                                encoder = File(dir, "encoder.onnx").absolutePath,
                                decoder = File(dir, "decoder.onnx").absolutePath,
                                joiner = File(dir, "joiner.onnx").absolutePath,
                            ),
                            tokens = File(dir, "tokens.txt").absolutePath,
                            numThreads = 2,
                        ),
                        endpointConfig = EndpointConfig(),
                        enableEndpoint = true,
                    ),
                )
                ready = true
                onLine("oído propio listo en ${System.currentTimeMillis() - t0} ms")
            } catch (t: Throwable) {
                onLine("oído propio falló: ${t.message}")
            } finally {
                loading = false
            }
        }
    }

    /** Escucha hasta que haya endpoint o silencio; entrega parciales y el texto final. */
    override fun listen(onPartial: (String) -> Unit, onFinal: (String) -> Unit, onError: (String) -> Unit) {
        val engine = rec ?: run { onError("sin oído propio"); return }
        if (listening) return
        listening = true
        Thread({
            var mic: AudioRecord? = null
            try {
                onLine("stt: creando stream")
                // shortcut: createStream(términos) se cuelga con muchas palabras; vacío hasta medir el formato
                val stream = engine.createStream("")
                onLine("stt: stream listo")
                // el wake ya tiene el micrófono abierto: se toma su audio y no se
                // cierra nada entre el "ivy" y la frase
                val useBus = com.nexus.voice.local.MicBus.live
                if (!useBus) {
                    val min = AudioRecord.getMinBufferSize(
                        16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    )
                    var tries = 0
                    while (tries < 4) {
                        mic = try {
                            AudioRecord(
                                MediaRecorder.AudioSource.MIC, 16000,
                                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                                maxOf(min, 16000 * 2),
                            )
                        } catch (t: Throwable) {
                            null
                        }
                        if (mic?.state == AudioRecord.STATE_INITIALIZED) break
                        runCatching { mic?.release() }
                        tries++
                        Thread.sleep(150)
                    }
                    if (mic == null || mic.state != AudioRecord.STATE_INITIALIZED) {
                        runCatching { mic?.release() }
                        mic = null
                        onError("micrófono no disponible (fuente MIC)")
                        return@Thread
                    }
                    onLine("stt: mic inicializado")
                    mic.startRecording()
                    onLine("mic abierto (${mic.audioSource}, ${mic.sampleRate} Hz)")
                } else {
                    onLine("stt: audio del wake")
                }
                val buf = ShortArray(1600) // 100 ms
                var silentReads = 0
                val started = System.currentTimeMillis()
                var lastText = ""
                var lastVoice = started
                var lastLevelAt = started
                while (listening) {
                    if (System.currentTimeMillis() - started > 12000) break
                    val chunk: ShortArray?
                    val read: Int
                    if (useBus) {
                        chunk = com.nexus.voice.local.MicBus.take(200)
                        read = chunk?.size ?: 0
                    } else {
                        chunk = buf
                        read = mic?.read(buf, 0, buf.size) ?: -1
                    }
                    if (read <= 0 || chunk == null) {
                        if (++silentReads == 10) onLine("el micrófono no entrega audio ($read)")
                        Thread.sleep(20)
                        continue
                    }
                    silentReads = 0
                    val samples = FloatArray(read) { chunk[it] / 32768f }
                    val peak = samples.maxOf { kotlin.math.abs(it) }
                    if (peak > 0.02f) lastVoice = System.currentTimeMillis()
                    if (System.currentTimeMillis() - (lastLevelAt) > 400) {
                        lastLevelAt = System.currentTimeMillis()
                        onLevel(peak)
                    }
                    stream.acceptWaveform(samples, 16000)
                    while (engine.isReady(stream)) engine.decode(stream)
                    val text = engine.getResult(stream).text
                    if (text != lastText) {
                        lastText = text
                        onPartial(text)
                    }
                    val silentFor = System.currentTimeMillis() - lastVoice
                    if (engine.isEndpoint(stream) || silentFor > 2500) break
                }
                mic?.stop()
                runCatching { stream.release() }
                onFinal(lastText.trim())
            } catch (t: Throwable) {
                onError("oído propio: ${t.message}")
            } finally {
                runCatching { mic?.release() }
                listening = false
            }
        }, "ivy-stt").start()
    }

    override fun stop() {
        listening = false
    }

    fun close() {
        stop()
        rec?.release()
        rec = null
        ready = false
        worker.shutdown()
    }

    /** Transcribe un wav de cualquier ruta con el modelo en streaming. */
    fun transcribeFile(file: File, onResult: (String, Long) -> Unit) {
        worker.execute {
            val engine = rec ?: run { onResult("kroko no cargado", 0); return@execute }
            val pcm = Wav.readFile(file) ?: run { onResult("no pude leer el wav", 0); return@execute }
            val started = System.currentTimeMillis()
            val stream = engine.createStream("")
            try {
                // igual que el banco: el wav entero de una vez
                stream.acceptWaveform(pcm.second, pcm.first)
                stream.inputFinished()
                while (engine.isReady(stream)) engine.decode(stream)
                val raw = engine.getResult(stream)
                onLine("stt: bruto '${raw.text}' tokens ${raw.tokens.size} listo ${engine.isReady(stream)}")
                onResult(raw.text.trim(), System.currentTimeMillis() - started)
            } catch (t: Throwable) {
                onResult("error: ${t.message}", 0)
            } finally {
                runCatching { stream.release() }
            }
        }
    }

    /** Banco: reconoce tres wav incluidos, mide tiempo y devuelve las líneas. */
    fun bench(onResult: (List<String>) -> Unit) {
        worker.execute {
            val engine = rec
            if (engine == null) {
                onResult(listOf("oído propio no cargado"))
                return@execute
            }
            val out = mutableListOf<String>()
            for (i in 0 until 3) {
                val pcm = try { readWavAsset("stt-sample-$i.wav") } catch (t: Throwable) { null }
                if (pcm == null) {
                    out.add("no pude leer stt-sample-$i.wav")
                    continue
                }
                val t0 = System.nanoTime()
                onLine("stt: creando stream")
                // shortcut: createStream(términos) se cuelga con muchas palabras; vacío hasta medir el formato
                val stream = engine.createStream("")
                onLine("stt: stream listo")
                stream.acceptWaveform(pcm.second, pcm.first)
                stream.inputFinished()
                while (engine.isReady(stream)) engine.decode(stream)
                val text = engine.getResult(stream).text
                val dt = (System.nanoTime() - t0) / 1e9
                val dur = pcm.second.size.toFloat() / pcm.first
                out.add("${"%.1f".format(dur)} s · %.2f s · RTF %.2f · %s".format(dt, dt / dur, text))
                stream.release()
            }
            onResult(out)
        }
    }

    /** wav PCM16 mono 16 kHz; devuelve (sampleRate, samples) */
    private fun readWavAsset(name: String): Pair<Int, FloatArray>? = try {
        context.assets.open(name).use { input ->
            val bytes = input.readBytes()
            var pos = 12
            var rate = 16000
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = (bytes[pos + 4].toInt() and 0xff) or
                    ((bytes[pos + 5].toInt() and 0xff) shl 8) or
                    ((bytes[pos + 6].toInt() and 0xff) shl 16) or
                    ((bytes[pos + 7].toInt() and 0xff) shl 24)
                if (id == "fmt ") {
                    rate = (bytes[pos + 12].toInt() and 0xff) or
                        ((bytes[pos + 13].toInt() and 0xff) shl 8) or
                        ((bytes[pos + 14].toInt() and 0xff) shl 16) or
                        ((bytes[pos + 15].toInt() and 0xff) shl 24)
                }
                if (id == "data") {
                    val n = minOf(size, bytes.size - pos - 8) / 2
                    val samples = FloatArray(n) {
                        val lo = bytes[pos + 8 + it * 2].toInt() and 0xff
                        val hi = bytes[pos + 9 + it * 2].toInt()
                        ((hi shl 8) or lo) / 32768f
                    }
                    val tail = FloatArray(rate) // 1 s de silencio para cerrar la frase
                    return rate to (samples + tail)
                }
                pos += 8 + size + (size and 1)
            }
        }
        null
    } catch (e: Exception) {
        null
    }

}
