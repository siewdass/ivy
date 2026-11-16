package com.nexus.voice.local

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager

/** Battery and network, for the launcher status line and the voice action. */
object DeviceStatus {

    fun battery(context: Context): Int =
        (context.getSystemService(BatteryManager::class.java))
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1

    fun network(context: Context): String = try {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return "sin red"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "sin red"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "datos"
            else -> "sin red"
        }
    } catch (e: Exception) {
        "sin red"
    }

    /** Verde, ámbar o rojo según la carga. */
    fun batteryColor(percent: Int): Int = when {
        percent in 0..15 -> 0xFFE5484D.toInt()
        percent in 16..35 -> 0xFFF5A524.toInt()
        else -> 0xFF30A46C.toInt()
    }

    /** Solo la velocidad: "433 Mbps", "datos" o "—". */
    fun networkLabel(context: Context): String {
        val kind = network(context)
        if (kind == "sin red") return "—"
        if (kind != "wifi") return "datos"
        val speed = try {
            @Suppress("DEPRECATION")
            (context.getSystemService(android.net.wifi.WifiManager::class.java))
                ?.connectionInfo?.linkSpeed ?: 0
        } catch (e: Exception) {
            0
        }
        return if (speed > 0) "$speed Mbps" else "—"
    }

    /** Spoken version for the voice action. */
    /** Hora en palabras, sin depender de la nube. */
    fun clock(): String {
        val now = java.util.Calendar.getInstance()
        val hour = now.get(java.util.Calendar.HOUR_OF_DAY)
        val minute = now.get(java.util.Calendar.MINUTE)
        val h12 = if (hour % 12 == 0) 12 else hour % 12
        val part = when {
            hour < 12 -> "de la mañana"
            hour < 20 -> "de la tarde"
            else -> "de la noche"
        }
        return if (minute == 0) "son las $h12 en punto $part" else "son las $h12 y $minute $part"
    }

    fun date(): String {
        val fmt = java.text.SimpleDateFormat("EEEE d 'de' MMMM", java.util.Locale("es", "ES"))
        return "hoy es ${fmt.format(java.util.Date())}"
    }

    fun spoken(context: Context): String {
        val battery = battery(context)
        val level = when {
            battery < 0 -> "no sé la batería"
            battery <= 15 -> "batería baja, $battery por ciento"
            battery >= 95 -> "batería llena, $battery por ciento"
            else -> "batería al $battery por ciento"
        }
        return "$level, ${network(context)}"
    }
}
