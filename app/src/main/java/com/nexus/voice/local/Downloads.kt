package com.nexus.voice.local

import android.content.Context
import com.nexus.voice.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicIntegerArray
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

    /**
     * Baja varios paquetes en paralelo a la caché, reanudando lo cortado. El
     * unzip posterior sigue siendo uno por vez: es lo único que no conviene
     * paralelizar en un teléfono.
     */
    @Synchronized
    fun prefetch(context: Context, files: List<String>, onLine: (String) -> Unit) {
        val base = BuildConfig.MODEL_BASE_URL.trimEnd('/')
        if (base.isBlank()) return
        val pending = files.distinct().filter { !File(context.cacheDir, it).exists() }
        if (pending.isEmpty()) return
        val pct = AtomicIntegerArray(pending.size)
        val threads = pending.mapIndexed { index, name ->
            Thread {
                val part = File(context.cacheDir, "$name.part")
                try {
                    fetch("$base/$name", part) { p ->
                        pct.set(index, p)
                        var sum = 0
                        for (i in 0 until pending.size) sum += pct.get(i)
                        State.percent = sum / pending.size
                        State.current = name
                    }
                    if (!part.renameTo(File(context.cacheDir, name))) {
                        onLine("no pude completar $name")
                    }
                } catch (e: Exception) {
                    onLine("no pude bajar $name: ${e.message}")
                }
            }.apply { start() }
        }
        threads.forEach { it.join() }
        State.percent = -1
        State.current = ""
    }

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
            // si el prefetch ya lo dejó en caché, no se vuelve a pedir
            if (temp.exists()) State.percent = 100 else download("$base/$file", temp, onLine)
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
        val part = File(target.path + ".part")
        fetch(url, part) { pct ->
            State.percent = pct / 10 * 10
            onLine("descargando ${target.name} ${pct / 10 * 10}%")
        }
        if (!part.renameTo(target)) error("no pude completar ${target.name}")
    }

    /** Descarga con reanudación: si el .part ya tiene bytes, pide el resto. */
    private fun fetch(url: String, target: File, onPercent: (Int) -> Unit) {
        val have = if (target.exists()) target.length() else 0L
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 120_000
            if (have > 0) setRequestProperty("Range", "bytes=$have-")
        }
        val code = connection.responseCode
        if (code != 200 && code != 206) error("HTTP $code")
        val resume = code == 206 && have > 0
        val total = connection.contentLengthLong + if (resume) have else 0L
        var done = if (resume) have else 0L
        if (!resume) target.delete()
        var lastPct = -10
        connection.inputStream.use { input ->
            FileOutputStream(target, resume).use { output ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n <= 0) break
                    output.write(buffer, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct >= lastPct + 5) {
                            lastPct = pct
                            onPercent(pct)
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
