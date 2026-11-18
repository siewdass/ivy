package com.nexus.voice.wake

/** Ring of speech embeddings. The classifier always eats the last 16. */
class FeatureBuffer(
    private val dim: Int = 96,
    private val maxLen: Int = 120,
    private val needed: Int = 16,
) {
    private val rows = ArrayDeque<FloatArray>()

    fun reset() {
        rows.clear()
    }

    fun append(embedding: FloatArray) {
        require(embedding.size == dim) { "expected $dim floats, got ${embedding.size}" }
        rows.addLast(embedding)
        while (rows.size > maxLen) rows.removeFirst()
    }

    /** Flattened last [needed] embeddings, or null while still warming up. */
    fun last(): FloatArray? {
        if (rows.size < needed) return null
        val out = FloatArray(needed * dim)
        var i = 0
        for (r in rows.size - needed until rows.size) {
            System.arraycopy(rows[r], 0, out, i * dim, dim)
            i++
        }
        return out
    }

    fun size(): Int = rows.size
}
