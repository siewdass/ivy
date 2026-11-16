package com.nexus.voice.local

import android.content.Context
import com.nexus.voice.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Todo lo pesado se descarga: voz, oído y modelos del wake. El APK solo lleva código.
 * Cada paquete es un zip que se descomprime en files/ y deja una marca `.ok`.
 */
object Downloads {

    /** Progreso visible en el wizard: cuántos paquetes están listos y cuál baja. */
    object State {
        @Volatile var current = ""
        @Volatile var percent = -1
    }

    private const val MARKER = ".ok"

    /** true si el paquete ya está descomprimido. dir vacío = files/ (wake). */
    fun ready(context: Context, dir: String): Boolean =
        File(if (dir.isEmpty()) context.filesDir else File(context.filesDir, dir), marker(dir)).exists()

    private fun marker(dir: String) = if (dir.isEmpty()) ".wake-ok" else MARKER

    @Synchronized
    fun zip(context: Context, file: String, dir: String, onLine: (String) -> Unit): Boolean {
        if (ready(context, dir)) return true
        val base = BuildConfig.MODEL_BASE_URL.trimEnd('/')
        if (base.isBlank()) {
            onLine("sin servidor de modelos: falta $file")
            return false
        }
        val target = if (dir.isEmpty()) context.filesDir else File(context.filesDir, dir)
        val temp = File(context.cacheDir, file)
        State.current = file
        State.percent = 0
        return try {
            download("$base/$file", temp, onLine)
            unzip(temp, target)
            temp.delete()
            File(target, marker(dir)).writeText("ok")
            State.current = ""
            State.percent = -1
            onLine("$file listo")
            true
        } catch (e: Exception) {
            // el paquete del wake va a files/ raíz: borrar todo ahí se llevaría el resto
            if (dir.isNotEmpty()) target.deleteRecursively()
            temp.delete()
            State.current = ""
            State.percent = -1
            onLine("no pude bajar $file: ${e.message}")
            false
        }
    }

    private fun download(url: String, target: File, onLine: (String) -> Unit) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 120_000
        }
        if (connection.responseCode != 200) error("HTTP ${connection.responseCode}")
        val total = connection.contentLengthLong
        var done = 0L
        var lastPct = -10
        connection.inputStream.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    output.write(buffer, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt() / 10 * 10
                        if (pct >= lastPct + 10) {
                            lastPct = pct
                            State.percent = pct
                            onLine("descargando ${target.name} $pct%")
                        }
                    }
                }
            }
        }
        if (total > 0 && done != total) error("descarga incompleta")
    }

    private fun unzip(zip: File, target: File) {
        target.mkdirs()
        ZipInputStream(zip.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val out = File(target, entry.name)
                if (!out.canonicalPath.startsWith(target.canonicalPath)) {
                    throw IllegalStateException("ruta inválida en el zip")
                }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { input.copyTo(it) }
                }
                input.closeEntry()
            }
        }
    }
}
