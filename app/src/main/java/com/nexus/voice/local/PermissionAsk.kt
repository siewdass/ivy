package com.nexus.voice.local

import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * Permisos que no se piden con el diálogo normal de Android (WRITE_SETTINGS y
 * compañía) se piden con aviso en la barra y una ventana para concederlos a mano.
 */
object PermissionAsk {

    private const val CHANNEL = "permisos"
    private const val PERMISSION_CODE = 7
    private val main = Handler(Looper.getMainLooper())
    private var lastShown = 0L

    fun settingsIntent(c: Context): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${c.packageName}"))

    fun has(c: Context, permission: String): Boolean =
        c.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Permiso normal de Android: lo pide el sistema con su diálogo. */
    fun askPermission(c: Context, permission: String, label: String): String {
        activityOf(c)?.requestPermissions(arrayOf(permission), PERMISSION_CODE)
        return "necesito permiso de $label"
    }

    /** Tools corre con el contexto de la aplicación: el diálogo necesita la actividad visible. */
    private fun activityOf(c: Context): android.app.Activity? =
        (c as? android.app.Activity) ?: com.nexus.voice.Ui.activity

    /** Confirmación para acciones irreversibles (enviar un mensaje, por ejemplo). */
    fun confirm(c: Context, title: String, text: String, onOk: () -> Unit) {
        main.post {
            val activity = activityOf(c) ?: return@post
            if (activity.isFinishing) return@post
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(text)
                .setPositiveButton("Enviar") { _, _ -> onOk() }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    /** Avisa y deja la ventana abierta; devuelve la frase que Ivy dice. */
    fun askSettings(c: Context): String {
        notify(c, "Permiso de ajustes", "Ivy necesita modificar ajustes para cambiar la rotación.", settingsIntent(c))
        dialog(
            c,
            "Permiso de ajustes",
            "Para cambiar la rotación, Ivy necesita modificar los ajustes del sistema. Se concede una sola vez.",
            settingsIntent(c),
        )
        return "necesito permiso para cambiar ajustes. Te dejé el aviso y la ventana para darlo"
    }

    private fun notify(c: Context, title: String, text: String, target: Intent) {
        try {
            val manager = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Permisos", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(
                c, 1, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = android.app.Notification.Builder(c, CHANNEL)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            manager.notify(1001, notification)
        } catch (e: Exception) {
            // sin permiso de notificaciones: queda la ventana
        }
    }

    private fun dialog(c: Context, title: String, text: String, target: Intent) {
        main.post {
            val now = System.currentTimeMillis()
            if (now - lastShown < 5000) return@post
            lastShown = now
            val activity = activityOf(c) ?: return@post
            if (activity.isFinishing) return@post
            AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(text)
                .setPositiveButton("Dar permiso") { _, _ ->
                    try {
                        c.startActivity(target)
                    } catch (e: Exception) {
                        c.startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                }
                .setNegativeButton("Ahora no", null)
                .show()
        }
    }
}
