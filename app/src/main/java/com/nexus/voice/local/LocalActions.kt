package com.nexus.voice.local

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.MediaStore

/** Runs [LocalCommand]s on the device. Returns a line to speak, or null if nothing matched. */
class LocalActions(private val context: Context) {

    /** shortcut: camera app opens with the shutter ready, the user still taps it (no silent capture). */
    fun photo(): String {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        if (intent.resolveActivity(context.packageManager) == null) return "no hay app de cámara"
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "cámara lista, toca el disparador"
    }

    private data class DefaultApp(val name: String, val aliases: List<String>, val build: () -> Intent)

    /** Words that mean "the default app for this job", not a package label. */
    private val defaultApps = listOf(
        DefaultApp("el navegador", listOf("navegador", "browser", "internet", "web")) {
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com"))
        },
        DefaultApp("el correo", listOf("correo", "email", "mail", "gmail")) {
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
        },
        DefaultApp("la galería", listOf("galeria", "fotos", "gallery", "photos")) {
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
        },
    )

    /** Used by the local router once it already knows the target. */
    fun openApp(query: String): String {
        val q = LocalParser.normalize(query)
        val pm = context.packageManager

        val words = q.split(' ')
        defaultApps.firstOrNull { app -> app.aliases.any { it in words } }?.let { app ->
            try {
                context.startActivity(app.build().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return "abriendo ${app.name}"
            } catch (e: Exception) {
                // no default app for this category, fall through to the label search
            }
        }

        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val best = pm.queryIntentActivities(launcher, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .map { (label, pkg) -> Triple(label, pkg, LocalParser.normalize(label)) }
            .filter { it.third.isNotEmpty() }
            .minByOrNull { (_, pkg, label) ->
                when {
                    label == q -> 0
                    label.startsWith(q) -> 1
                    label.contains(q) -> 2
                    pkg.contains(q) -> 3
                    else -> Int.MAX_VALUE
                }
            }
            ?.takeIf { (_, _, label) -> label.contains(q) }

        if (best == null) return "no encuentro $query"

        val intent = pm.getLaunchIntentForPackage(best.second)
            ?: return "no puedo abrir ${best.first}"
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "abriendo ${best.first}"
    }

    /** Cambiar ajustes del sistema exige un permiso especial que el usuario concede a mano. */
    fun canChangeSettings(): Boolean = android.provider.Settings.System.canWrite(context)

    fun rotation(on: Boolean): String {
        if (!canChangeSettings()) return PermissionAsk.askSettings(context)
        return try {
            android.provider.Settings.System.putInt(
                context.contentResolver,
                android.provider.Settings.System.ACCELEROMETER_ROTATION,
                if (on) 1 else 0,
            )
            if (on) "rotación automática encendida" else "rotación automática apagada"
        } catch (e: Exception) {
            "no pude cambiar la rotación"
        }
    }

    private fun brightnessPercent(): Int =
        android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255

    fun brightness(percent: Int): String {
        if (!canChangeSettings()) return PermissionAsk.askSettings(context)
        val pct = percent.coerceIn(5, 100) // por debajo de 5% la pantalla queda ilegible
        return try {
            val cr = context.contentResolver
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, pct * 255 / 100)
            "brillo al $pct por ciento"
        } catch (e: Exception) {
            "no pude cambiar el brillo"
        }
    }

    fun brightnessBy(delta: Int): String = brightness(brightnessPercent() + delta)

    fun autoBrightness(on: Boolean): String {
        if (!canChangeSettings()) return PermissionAsk.askSettings(context)
        return try {
            android.provider.Settings.System.putInt(
                context.contentResolver,
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                if (on) android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                else android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            )
            if (on) "brillo automático encendido" else "brillo automático apagado"
        } catch (e: Exception) {
            "no pude cambiar el brillo automático"
        }
    }

    fun torch(on: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "este teléfono no tiene linterna"
            cm.setTorchMode(id, on)
            if (on) "linterna encendida" else "linterna apagada"
        } catch (e: Exception) {
            "no puedo con la linterna"
        }
    }
}
