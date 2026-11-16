package com.nexus.voice

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Archivo de registro para poder mandarlo sin adb. */
object Diag {

    private const val MAX = 256 * 1024
    private var dir: File? = null
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun init(context: Context) {
        if (dir == null) dir = File(context.applicationContext.filesDir, "logs").apply { mkdirs() }
    }

    fun add(line: String) {
        val d = dir ?: return
        synchronized(this) {
            val file = File(d, "ivy.log")
            if (file.length() > MAX) file.renameTo(File(d, "ivy.old.log"))
            runCatching { file.appendText("${stamp.format(Date())} $line\n") }
        }
    }

    /** Cabecera con el equipo y la versión, más el registro completo. */
    fun text(context: Context): String {
        val d = File(context.filesDir, "logs")
        val body = File(d, "ivy.old.log").takeIf { it.exists() }?.readText().orEmpty() +
            File(d, "ivy.log").takeIf { it.exists() }?.readText().orEmpty()
        val head = "Ivy ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +
            "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n\n"
        return head + body.takeLast(200_000).ifBlank { "sin registros todavía\n" }
    }
}
