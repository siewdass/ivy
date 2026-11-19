package com.nexus.voice.voice

/** Lo mínimo que el turno de voz necesita de un oído: kroko o moonshine. */
interface Ear {
    val ready: Boolean
    fun ensureLoading()
    fun listen(onPartial: (String) -> Unit, onFinal: (String) -> Unit, onError: (String) -> Unit)
    fun stop()
}
