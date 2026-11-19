package com.nexus.voice.voice

import android.content.Context

/** Lee los wav de prueba que vienen en assets (PCM16 mono). */
object Wav {
    /** Devuelve (sampleRate, samples) o null si no está. */
    fun read(context: Context, name: String): Pair<Int, FloatArray>? = try {
        context.assets.open(name).use { parse(it.readBytes()) }
    } catch (e: Exception) {
        null
    }

    fun readFile(file: java.io.File): Pair<Int, FloatArray>? = try {
        parse(file.readBytes())
    } catch (e: Exception) {
        null
    }

    private fun parse(bytes: ByteArray): Pair<Int, FloatArray>? = try {
        run {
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
                    val tail = FloatArray(rate)
                    return rate to (samples + tail)
                }
                pos += 8 + size + (size and 1)
            }
            null
        }
    } catch (e: Exception) {
        null
    }
}
