package com.nexus.voice.local

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/** Nivel y espectro del micrófono, publicado por el servicio para el HUD. */
object AudioBus {

    private const val BINS = 32
    private const val WINDOW = 1024
    private const val SR = 16000f

    @Volatile var level = 0f
    @Volatile var spectrum = FloatArray(BINS)
    private var calls = 0

    fun push(pcm: ShortArray, n: Int) {
        if (n <= 0) return
        var sum = 0.0
        for (i in 0 until n) {
            val v = pcm[i] / 32768.0
            sum += v * v
        }
        level = sqrt(sum / n).toFloat().coerceIn(0f, 1f)

        if (++calls % 3 != 0) return  // espectro a ~4 Hz, suficiente para el ojo
        val len = minOf(n, WINDOW)
        val out = FloatArray(BINS)
        for (b in 0 until BINS) {
            val freq = 120.0 * Math.pow(4000.0 / 120.0, b / (BINS - 1.0))
            out[b] = goertzel(pcm, len, freq.toFloat()).coerceIn(0f, 1f)
        }
        spectrum = out
    }

    /** Magnitud de una frecuencia concreta, normalizada 0..1. */
    private fun goertzel(pcm: ShortArray, n: Int, freq: Float): Float {
        val w = 2.0 * PI * freq / SR
        val c = 2.0 * cos(w)
        var s1 = 0.0
        var s2 = 0.0
        for (i in 0 until n) {
            val s0 = pcm[i] / 32768.0 + c * s1 - s2
            s2 = s1
            s1 = s0
        }
        val mag = sqrt(s1 * s1 + s2 * s2 - c * s1 * s2) / (n / 2.0)
        return (mag * 12.0).toFloat()
    }
}
