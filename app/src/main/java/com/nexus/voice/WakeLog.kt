package com.nexus.voice

import java.util.concurrent.CopyOnWriteArrayList

/** Tiny log bus so the service can write into the home screen without extras. */
object WakeLog {
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    fun add(line: String) {
        android.util.Log.d("Nexus", line)
        Diag.add(line)
        listeners.forEach { it(line) }
    }

    fun observe(listener: (String) -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun stop(listener: (String) -> Unit) {
        listeners.remove(listener)
    }
}
