package com.nexus.voice.local

import android.content.Context
import java.io.File

/**
 * El pipeline del wake (mel, embedding y clasificador) vive en `files/`. Se baja
 * como un solo paquete `wake.zip` y se descomprime ahí mismo.
 */
object ModelStore {

    fun names(context: Context): List<String> = listOf(
        "melspectrogram.tflite",
        "embedding_model.tflite",
        context.assets.open("wake.txt").bufferedReader().use { it.readText().trim() },
    )

    /** Deja los modelos en `files/`. Devuelve true solo si están todos. */
    @Synchronized
    fun ensure(context: Context, onLine: (String) -> Unit): Boolean {
        if (present(context)) return true
        if (!Downloads.zip(context, "wake.zip", "", onLine)) return false
        if (present(context)) return true
        onLine("el paquete del wake llegó incompleto")
        return false
    }

    private fun present(context: Context): Boolean =
        names(context).all { File(context.filesDir, it).length() > 100_000 }
}
