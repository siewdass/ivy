package com.nexus.voice.wake

/**
 * Mel frames from the melspectrogram model, normalised the way openWakeWord expects
 * (`raw / 10 + 2`), with a constant 76-frame window. Pure Kotlin so it can be unit tested.
 */
class MelBuffer(
    private val bins: Int = 32,
    private val window: Int = 76,
    private val maxLen: Int = 970,
) {
    private val rows = ArrayDeque<FloatArray>()

    init {
        repeat(window) { rows.addLast(FloatArray(bins) { 1f }) }
    }

    /** Vuelve al estado inicial: el audio del turno no debe sesgar el wake. */
    fun reset() {
        rows.clear()
        repeat(window) { rows.addLast(FloatArray(bins) { 1f }) }
    }

    fun append(flat: FloatArray, frames: Int) {
        for (f in 0 until frames) {
            val row = FloatArray(bins)
            for (b in 0 until bins) {
                val v = flat[f * bins + b]
                row[b] = if (v.isFinite()) v / 10f + 2f else 2f
            }
            rows.addLast(row)
        }
        while (rows.size > maxLen) rows.removeFirst()
    }

    /** Last [window] frames, flattened row-major: window * bins floats. */
    fun window(): FloatArray {
        val out = FloatArray(window * bins)
        var i = 0
        for (r in rows.size - window until rows.size) {
            System.arraycopy(rows[r], 0, out, i * bins, bins)
            i++
        }
        return out
    }

    fun size(): Int = rows.size
}
