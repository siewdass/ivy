package com.nexus.voice

/** One-shot signal from the service to the (single) home screen. */
object WakeSignal {
    @Volatile
    var listener: ((Float) -> Unit)? = null

    fun emit(score: Float) {
        listener?.invoke(score)
    }
}
