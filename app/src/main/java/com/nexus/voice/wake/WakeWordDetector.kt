package com.nexus.voice.wake

import android.content.Context
import com.nexus.voice.WakeLog
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * openWakeWord pipeline, ported 1:1: 80 ms of int16 audio -> melspectrogram (32 bins)
 * -> speech embedding (96) -> classifier over 16 embeddings -> probability.
 *
 * Audio is fed unscaled int16-as-float and mel output is normalised with `raw / 10 + 2`,
 * exactly like openWakeWord's AudioFeatures. Models output probabilities already,
 * so no sigmoid is applied.
 */
class WakeWordDetector(context: Context, private val onWake: (Float) -> Unit) {

    companion object {
        const val SAMPLE_RATE = 16000
        const val CHUNK = 1280            // 80 ms
        private const val BINS = 32
        private const val EMB_DIM = 96
        private const val MEL_FRAMES = 76
        private const val FEATURES = 16
        private const val THRESHOLD = 0.5f
        private const val DEBOUNCE_MS = 3000L
        private const val TAIL = 480            // mel model gets 3 extra frames of context
        private const val WINDOW = CHUNK + TAIL
    }

    /** Debug: peak score seen, used by the wav replay check. */
    var debugMax = 0f
        private set

    private val melModel: Interpreter
    private val embedModel: Interpreter
    private val classifier: Interpreter

    private val melIn: ByteBuffer
    private val melOut: ByteBuffer
    private val embIn: ByteBuffer
    private val embOut: ByteBuffer
    private val clfIn: ByteBuffer
    private val clfOut: ByteBuffer

    private val pending = ShortArray(CHUNK)
    private var pendingLen = 0
    private val raw = ShortArray(WINDOW)

    private val melBuffer = MelBuffer(bins = BINS, window = MEL_FRAMES)
    private val featureBuffer = FeatureBuffer(dim = EMB_DIM, needed = FEATURES)

    private var lastWake = 0L
    private var bestScore = 0f
    private var lastBestLog = 0L

    init {
        melModel = Interpreter(load(context, "melspectrogram.tflite"))
        embedModel = Interpreter(load(context, "embedding_model.tflite"))
        classifier = Interpreter(load(context, wakeModelName(context)))

        melModel.resizeInput(0, intArrayOf(1, WINDOW))
        melModel.allocateTensors()
        embedModel.resizeInput(0, intArrayOf(1, MEL_FRAMES, BINS, 1))
        embedModel.allocateTensors()
        classifier.resizeInput(0, intArrayOf(1, FEATURES, EMB_DIM))
        classifier.allocateTensors()

        melIn = direct(WINDOW * 4)
        melOut = direct(melModel.getOutputTensor(0).numBytes())
        embIn = direct(MEL_FRAMES * BINS * 4)
        embOut = direct(embedModel.getOutputTensor(0).numBytes())
        clfIn = direct(FEATURES * EMB_DIM * 4)
        clfOut = direct(classifier.getOutputTensor(0).numBytes())

        WakeLog.add(
            "modelos cargados: mel ${melOut.capacity() / 4}, emb ${embOut.capacity() / 4}, " +
                "clf ${clfOut.capacity() / 4} floats",
        )
    }

    private fun direct(bytes: Int): ByteBuffer =
        ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    private fun load(context: Context, name: String): ByteBuffer {
        val file = java.io.File(context.filesDir, name)
        if (file.length() > 0) {
            FileInputStream(file).use { return it.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length()) }
        }
        context.assets.openFd(name).use { fd ->
            FileInputStream(fd.fileDescriptor).use { stream ->
                return stream.channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    fd.startOffset,
                    fd.declaredLength,
                )
            }
        }
    }

    /** Feed int16 PCM; any length works, it is chunked internally. */
    fun feed(pcm: ShortArray, count: Int) {
        var offset = 0
        while (offset < count) {
            val take = minOf(CHUNK - pendingLen, count - offset)
            System.arraycopy(pcm, offset, pending, pendingLen, take)
            pendingLen += take
            offset += take
            if (pendingLen == CHUNK) {
                pendingLen = 0
                processChunk()
            }
        }
    }

    private fun processChunk() {
        // openWakeWord AudioFeatures._streaming_melspectrogram: 1280 new samples after a
        // 480-sample tail, raw int16 magnitudes, the model returns 8 new mel frames.
        System.arraycopy(raw, CHUNK, raw, 0, TAIL)
        for (i in 0 until CHUNK) raw[TAIL + i] = pending[i]

        melIn.asFloatBuffer().apply {
            clear()
            for (i in 0 until WINDOW) put(raw[i].toFloat())
            rewind()
        }
        melModel.run(melIn, melOut)

        melOut.rewind()
        val melFloats = melOut.asFloatBuffer()
        val frames = melFloats.capacity() / BINS
        val flat = FloatArray(frames * BINS)
        melFloats.get(flat)
        melBuffer.append(flat, frames)

        embIn.asFloatBuffer().apply {
            clear()
            put(melBuffer.window())
            rewind()
        }
        embedModel.run(embIn, embOut)

        val embedding = FloatArray(EMB_DIM)
        embOut.rewind()
        embOut.asFloatBuffer().get(embedding)
        featureBuffer.append(embedding)

        val features = featureBuffer.last() ?: return
        clfIn.asFloatBuffer().apply {
            clear()
            put(features)
            rewind()
        }
        classifier.run(clfIn, clfOut)

        clfOut.rewind()
        // wake models from openwakeword.com already output a probability
        val score = clfOut.asFloatBuffer().get(0)
        if (score > debugMax) debugMax = score

        // calibración: pico cada 3 s, para ver qué tan fuerte llega la voz
        if (score > bestScore) bestScore = score
        val now = System.currentTimeMillis()
        if (now - lastBestLog > 3000) {
            lastBestLog = now
            if (com.nexus.voice.BuildConfig.DEBUG) WakeLog.add("score max %.2f".format(bestScore))
            bestScore = 0f
        }

        if (score >= THRESHOLD && now - lastWake >= DEBOUNCE_MS) {
            lastWake = now
            onWake(score)
        }
    }

    /** Descarta el audio del turno antes de volver a escuchar "ivy". */
    fun reset() {
        pendingLen = 0
        raw.fill(0)
        melBuffer.reset()
        featureBuffer.reset()
        lastWake = System.currentTimeMillis()
    }

    fun close() {
        melModel.close()
        embedModel.close()
        classifier.close()
    }

    /** Wake word is swappable: drop the .tflite in assets and name it in wake.txt. */
    private fun wakeModelName(context: Context): String =
        context.assets.open("wake.txt").bufferedReader().use { it.readText().trim() }
}
