package com.nexus.voice.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BuffersTest {

    @Test
    fun melWindowSlidesByEightFramesPerChunk() {
        val buffer = MelBuffer(bins = 32, window = 76, maxLen = 970)
        assertEquals(76, buffer.size())

        // one 80 ms chunk produces 8 mel frames in the real model
        repeat(3) { chunk ->
            val flat = FloatArray(8 * 32) { i -> (chunk * 8 * 32 + i).toFloat() }
            buffer.append(flat, 8)
            assertEquals(76 + 8 * (chunk + 1), buffer.size())
        }

        val window = buffer.window()
        assertEquals(76 * 32, window.size)
        // window covers the last 76 of 100 rows, so chunk 0 frame 0 sits at row 52
        assertEquals(2f, window[52 * 32], 1e-6f)
        // last row is the last frame of chunk 2 -> (23*32 + 31) / 10 + 2
        val lastRaw = (23 * 32 + 31).toFloat()
        assertEquals(lastRaw / 10f + 2f, window[window.size - 1], 1e-6f)
    }

    @Test
    fun melBufferDropsOldestRowsPastMaxLen() {
        val buffer = MelBuffer(bins = 32, window = 76, maxLen = 100)
        repeat(10) { buffer.append(FloatArray(8 * 32), 8) }
        assertEquals(100, buffer.size())
    }

    @Test
    fun featureBufferNeedsSixteenEmbeddings() {
        val buffer = FeatureBuffer(dim = 96, needed = 16)
        repeat(15) { buffer.append(FloatArray(96) { it.toFloat() }) }
        assertNull(buffer.last())
        buffer.append(FloatArray(96) { it.toFloat() })
        val flat = buffer.last()
        assertNotNull(flat)
        assertEquals(16 * 96, flat!!.size)
    }
}
