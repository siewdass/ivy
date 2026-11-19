package com.nexus.voice.wake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.nexus.voice.BuildConfig
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import com.nexus.voice.WakeSignal
import com.nexus.voice.WakeLog
import com.nexus.voice.local.ModelStore

/** Foreground service that owns the microphone and the detector. */
class WakeWordService : Service() {

    private var thread: Thread? = null
    @Volatile private var running = false
    /** En pausa por un turno de voz: suelta el micrófono pero mantiene los modelos. */
    @Volatile private var paused = false
    private var detector: WakeWordDetector? = null
    /** En silencio no se ejecutan los modelos del wake. */
    private val gate = MicGate()
    private var record: AudioRecord? = null
    private var dumpUntil = 0L
    private var dump: java.io.FileOutputStream? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        com.nexus.voice.Diag.init(this)
        startForegroundWithNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.getStringExtra("action")) {
            // el turno usa el mismo stream: se deja de detectar, no se cierra el micrófono
            "pause" -> { paused = true; gate.reset(); return START_STICKY }
            "resume" -> { paused = false; detector?.reset(); gate.reset() }
        }
        intent?.getStringExtra("wav")?.let { replay(it); return START_NOT_STICKY }
        intent?.getStringExtra("tcp")?.let { startTcp(); return START_STICKY }
        intent?.getStringExtra("dump")?.let { dumpUntil = System.currentTimeMillis() + 12_000 }
        if (running) return START_STICKY
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            WakeLog.add("sin permiso de micrófono")
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        thread = Thread { loop() }.apply {
            name = "wake-audio"
            start()
        }
        return START_STICKY
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        if (!ModelStore.ensure(this) { WakeLog.add(it) }) {
            running = false
            return
        }
        try {
            detector = WakeWordDetector(this) { score ->
                WakeLog.add("despertó (score %.2f)".format(score))
                vibrate()
                WakeSignal.emit(score)
            }
            val buffer = ShortArray(WakeWordDetector.CHUNK)
            var lastLevel = 0L
            var silentReads = 0
            var announced = false
            while (running) {
                val rec = record ?: openMic()
                if (rec == null) {
                    Thread.sleep(300)
                    continue
                }
                if (!announced) {
                    announced = true
                    WakeLog.add("escuchando")
                }
                val read = rec.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    silentReads++
                    if (silentReads == 50) WakeLog.add("el micrófono no entrega audio ($read)")
                    if (silentReads > 80) closeMic()   // reintenta abrirlo
                    Thread.sleep(20)
                    continue
                }
                silentReads = 0
                // en pausa el turno toma este mismo audio: no se cierra el micrófono
                if (!paused) {
                    // el pre-roll se entrega aparte para no perder el arranque de "ivy"
                    val speech = gate.accept(buffer, read) { pcm, n -> detector?.feed(pcm, n) }
                    if (speech) detector?.feed(buffer, read)
                    else if (gate.ended) {
                        detector?.reset()
                        if (com.nexus.voice.BuildConfig.DEBUG) WakeLog.add("vad: silencio")
                    }
                }
                com.nexus.voice.local.AudioBus.push(buffer, read)
                com.nexus.voice.local.MicBus.offer(buffer, read)
                // debug: dump raw mic PCM so it can be scored offline
                if (dumpUntil > 0) {
                    val now = System.currentTimeMillis()
                    if (now < dumpUntil) {
                        val out = dump ?: java.io.FileOutputStream(java.io.File(filesDir, "mic.pcm")).also { dump = it }
                        val bytes = java.nio.ByteBuffer.allocate(read * 2)
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until read) bytes.putShort(buffer[i])
                        out.write(bytes.array())
                    } else {
                        dump?.close()
                        dump = null
                        dumpUntil = 0
                        WakeLog.add("dump listo")
                    }
                }
                // proves the host mic is live; silence means macOS denied microphone access
                val now = System.currentTimeMillis()
                if (BuildConfig.DEBUG && now - lastLevel > 3000) {
                    lastLevel = now
                    android.util.Log.d("Nexus", "mic pico ${buffer.maxOf { kotlin.math.abs(it.toInt()) }}")
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("Nexus", "wake loop falló", e)
            WakeLog.add("error de audio: $e")
        } finally {
            closeMic()
            running = false
            detector?.close()
            detector = null
        }
    }

    private fun openMic(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(
            WakeWordDetector.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                WakeWordDetector.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min, WakeWordDetector.CHUNK * 2 * 4),
            )
        } catch (t: Throwable) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            WakeLog.add("micrófono no disponible (${rec?.state ?: -1})")
            runCatching { rec?.release() }
            return null
        }
        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            WakeLog.add("el micrófono no arrancó (${rec.recordingState})")
            rec.release()
            return null
        }
        record = rec
        return rec
    }

    private fun closeMic() {
        val rec = record ?: return
        record = null
        runCatching { rec.stop() }
        runCatching { rec.release() }
    }

    /** Debug: run a 16 kHz mono WAV through the detector, no microphone involved. */
    private fun replay(path: String) {
        try {
            val bytes = java.io.File(path).readBytes()
            val pcm = ShortArray((bytes.size - 44) / 2)
            java.nio.ByteBuffer.wrap(bytes, 44, bytes.size - 44)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
            val detector = WakeWordDetector(this) {}
            detector.feed(pcm, pcm.size)
            WakeLog.add("replay max %.3f".format(detector.debugMax))
            android.util.Log.d("Nexus", "replay max %.3f".format(detector.debugMax))
            detector.close()
        } catch (e: Exception) {
            WakeLog.add("replay falló: $e")
        }
        stopSelf()
    }

    /**
     * Debug: take 16 kHz mono PCM from a TCP socket instead of the mic.
     * `adb forward tcp:9999 tcp:9999` then ffmpeg from the host. The emulator's
     * virtual mic drops most of the audio, this path does not.
     */
    private fun startTcp() {
        if (running) return
        running = true
        thread = Thread {
            if (!ModelStore.ensure(this) { WakeLog.add(it) }) {
                running = false
                return@Thread
            }
            try {
                java.net.ServerSocket(9999).use { server ->
                    WakeLog.add("tcp escuchando 9999")
                    server.accept().use { socket ->
                        WakeLog.add("tcp conectado")
                        val detector = WakeWordDetector(this) { score ->
                            WakeLog.add("despertó (score %.2f)".format(score))
                            vibrate()
                            WakeSignal.emit(score)
                        }
                        val pcm = ShortArray(WakeWordDetector.CHUNK)
                        val bytes = ByteArray(pcm.size * 2)
                        val input = socket.getInputStream()
                        while (running) {
                            var read = 0
                            while (read < bytes.size) {
                                val r = input.read(bytes, read, bytes.size - read)
                                if (r < 0) break
                                read += r
                            }
                            if (read < bytes.size) break
                            java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                                .asShortBuffer().get(pcm)
                            detector.feed(pcm, pcm.size)
                        }
                        detector.close()
                        WakeLog.add("tcp fin")
                    }
                }
            } catch (e: Exception) {
                WakeLog.add("tcp falló: $e")
            } finally {
                running = false
            }
        }.apply { name = "wake-tcp"; start() }
    }

    private fun vibrate() {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        if (vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun startForegroundWithNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel("wake", "Escucha", NotificationManager.IMPORTANCE_MIN)
            )
        }
        val notification = Notification.Builder(this, "wake")
            .setContentTitle("Ivy")
            .setContentText("Escuchando \"ivy\"")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    override fun onDestroy() {
        running = false
        paused = false
        closeMic()
        thread?.join(500)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
