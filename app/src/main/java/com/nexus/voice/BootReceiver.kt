package com.nexus.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nexus.voice.wake.WakeWordService

/** Tras reiniciar, vuelve a escuchar la palabra de activación si el usuario la dejó activa. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.listening(context)) return
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        try {
            context.startForegroundService(Intent(context, WakeWordService::class.java))
        } catch (e: Exception) {
            WakeLog.add("no pude reanudar la escucha al reiniciar: ${e.message}")
        }
    }
}
