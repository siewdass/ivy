package com.nexus.voice.local

import android.content.Context
import com.nexus.voice.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Los modelos del pipeline (mel, embedding y wake word) viven en `files/`, no en el APK.
 * En el arranque: si faltan se descargan de `MODEL_BASE_URL`; si esa URL no está
 * configurada, se copian desde assets para no dejar la app sorda en desarrollo.
 */
object ModelStore {

    fun names(context: Context): List<String> = listOf(
        "melspectrogram.tflite",
        "embedding_model.tflite",
        context.assets.open("wake.txt").bufferedReader().use { it.readText().trim() },
    )

    /** Deja los modelos en `files/`. Devuelve true solo si están todos. */
    @Synchronized
    fun ensure(context: Context, onLine: (String) -> Unit): Boolean = names(context).all { name ->
        val target = File(context.filesDir, name)
        when {
            // un archivo truncado o una página de error no sirve: los modelos pasan de 400 KB
            target.length() > 100_000 -> true
            BuildConfig.MODEL_BASE_URL.isNotBlank() ->
                download(BuildConfig.MODEL_BASE_URL.trimEnd('/') + "/" + name, target, onLine) ||
                    copyAsset(context, name, target, onLine)   // sin servidor: los del APK
            else -> copyAsset(context, name, target, onLine)
        }
    }

    private fun download(url: String, target: File, onLine: (String) -> Unit): Boolean = try {
        onLine("descargando ${target.name}")
        val temp = File(target.parentFile, target.name + ".part")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
        }
        if (connection.responseCode != 200) throw IllegalStateException("HTTP ${connection.responseCode}")
        connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
        temp.renameTo(target) || target.length() > 100_000
    } catch (e: Exception) {
        target.delete()
        onLine("no pude descargar ${target.name}: ${e.message}")
        false
    }

    private fun copyAsset(context: Context, name: String, target: File, onLine: (String) -> Unit): Boolean =
        try {
            context.assets.open(name).use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
            true
        } catch (e: Exception) {
            onLine("falta el modelo $name y no hay URL para descargarlo")
            false
        }
}
