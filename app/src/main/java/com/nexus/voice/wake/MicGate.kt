package com.nexus.voice.wake

import android.os.SystemClock

/**
 * Compuerta de voz antes del wake word: en silencio no se ejecutan los tres
 * modelos TFLite. Guarda 1,3 s de pre-roll para no perder el arranque de "ivy"
 * y sigue entregando 0,7 s después de la última voz, cuando la palabra todavía
 * puede estar terminando.
 */
class MicGate(
    private val threshold: Float = 0.012f,
    private val prerollChunks: Int = 16,
    private val tailMs: Long = 700,
) {

    private val preroll = ArrayDeque<ShortArray>()
    private var speaking = false
    private var lastVoice = 0L

    /** El silencio acaba de empezar: el detector debe olvidar el audio viejo. */
    var ended = false
        private set

    /** true = este bloque va al detector (y al arrancar voz ya entregó el pre-roll). */
    fun accept(pcm: ShortArray, n: Int, onAudio: (ShortArray, Int) -> Unit): Boolean {
        if (n <= 0) return false
        ended = false
        val now = SystemClock.elapsedRealtime()
        val voice = peak(pcm, n) >= threshold

        if (voice) {
            if (!speaking) {
                speaking = true
                // el clasificador necesita ~1,3 s de contexto: se lo damos de golpe
                for (old in preroll) onAudio(old, old.size)
            }
            lastVoice = now
        }

        if (speaking && now - lastVoice > tailMs) {
            speaking = false
            ended = true
            preroll.clear()
            return false
        }

        preroll.addLast(pcm.copyOf(n))
        while (preroll.size > prerollChunks) preroll.removeFirst()
        return speaking
    }

    fun reset() {
        speaking = false
        lastVoice = 0L
        ended = false
        preroll.clear()
    }

    private fun peak(pcm: ShortArray, n: Int): Float {
        var max = 0
        for (i in 0 until n) {
            val v = kotlin.math.abs(pcm[i].toInt())
            if (v > max) max = v
        }
        return max / 32768f
    }
}
