package com.nexus.voice.local

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.MediaStore

/** Runs [LocalCommand]s on the device. Returns a line to speak, or null if nothing matched. */
class LocalActions(private val context: Context) {

    fun handle(text: String): String? = when (val cmd = LocalParser.parse(text)) {
        null -> null
        is LocalCommand.OpenApp -> openApp(cmd.query)
        is LocalCommand.Torch -> torch(cmd.on)
        is LocalCommand.Photo -> photo()
        is LocalCommand.Notifications -> com.nexus.voice.notify.NotifyStore.summary()
        is LocalCommand.Status -> DeviceStatus.spoken(context)
        is LocalCommand.Rotation -> rotation(cmd.on)
    }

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

    fun requestSettingsPermission() {
        try {
            context.startActivity(
                Intent(
                    android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    android.net.Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun rotation(on: Boolean): String {
        if (!canChangeSettings()) {
            requestSettingsPermission()
            return "necesito permiso para cambiar ajustes; dámelo en la pantalla que abrí"
        }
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
