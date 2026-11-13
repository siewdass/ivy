package com.nexus.voice.local

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.StatFs

/** CPU, RAM y disco del teléfono. Sin permisos: /proc/stat, MemoryInfo y StatFs. */
object SysStats {

    private var lastCpuTime = 0L
    private var lastWall = 0L

    /**
     * % de CPU de esta app desde la última llamada.
     * /proc/stat está bloqueado para apps normales en Android 10+, así que se mide el proceso.
     */
    @Synchronized
    fun cpu(): Int {
        val threadTime = android.os.Process.getElapsedCpuTime()
        val wall = android.os.SystemClock.elapsedRealtime()
        val dCpu = threadTime - lastCpuTime
        val dWall = wall - lastWall
        lastCpuTime = threadTime
        lastWall = wall
        if (dWall <= 0) return -1
        return (dCpu * 100 / dWall).toInt().coerceIn(0, 100)
    }

    private var lastRx = -1L
    private var lastTx = -1L
    private var lastNet = 0L

    /** Mbps reales de bajada+subida desde la última llamada (TrafficStats). */
    @Synchronized
    fun netMbps(): Float {
        val rx = android.net.TrafficStats.getTotalRxBytes()
        val tx = android.net.TrafficStats.getTotalTxBytes()
        val now = android.os.SystemClock.elapsedRealtime()
        if (rx < 0 || tx < 0) return 0f
        if (lastRx < 0) {
            lastRx = rx; lastTx = tx; lastNet = now
            return 0f
        }
        val seconds = (now - lastNet) / 1000.0
        val bytes = (rx - lastRx) + (tx - lastTx)
        lastRx = rx; lastTx = tx; lastNet = now
        if (seconds <= 0) return 0f
        return (bytes * 8 / seconds / 1e6).toFloat()
    }

    fun ram(context: Context): Int = try {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(ActivityManager::class.java)).getMemoryInfo(info)
        ((info.totalMem - info.availMem) * 100 / info.totalMem).toInt()
    } catch (e: Exception) {
        -1
    }

    fun disk(): Int = try {
        val fs = StatFs(Environment.getDataDirectory().path)
        val used = fs.totalBytes - fs.availableBytes
        (used * 100 / fs.totalBytes).toInt()
    } catch (e: Exception) {
        -1
    }
}
