package com.nexus.voice.local

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Un solo dueño del micrófono. El servicio del wake lo mantiene abierto y
 * reparte las muestras al STT durante el turno: así no se cierra y se vuelve a
 * abrir entre "ivy" y la frase, que costaba cerca de un segundo.
 */
object MicBus {

    /** 40 tramas de 80 ms: 3,2 s de cola. Si sobra, se descarta lo más viejo. */
    private const val MAX_FRAMES = 40

    private val queue = ArrayBlockingQueue<ShortArray>(MAX_FRAMES)

    /** true mientras el servicio del wake está entregando audio. */
    @Volatile
    var live = false
        private set

    fun begin() {
        queue.clear()
        live = true
    }

    fun end() {
        live = false
        queue.clear()
    }

    /** Desde el hilo de audio del wake: nunca bloquea al detector. */
    fun offer(pcm: ShortArray, n: Int) {
        if (!live || n <= 0) return
        val copy = ShortArray(n)
        System.arraycopy(pcm, 0, copy, 0, n)
        while (!queue.offer(copy)) queue.poll()
    }

    /** Null si no llegó audio en el plazo. */
    fun take(timeoutMs: Long): ShortArray? = queue.poll(timeoutMs, TimeUnit.MILLISECONDS)
}
