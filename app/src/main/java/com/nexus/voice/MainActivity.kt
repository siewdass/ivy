package com.nexus.voice

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.nexus.voice.voice.VoiceFlow
import com.nexus.voice.wake.WakeWordService

/** Immersive home screen: nothing but the orb and the last few log lines. */
class MainActivity : Activity() {

    private lateinit var orb: HudView
    private lateinit var logView: TextView
    private lateinit var clock: TextView
    private var listening = false
    /** Hay un flujo de voz en curso: el wake no debe retomar el micrófono hasta que termine. */
    private var flowActive = false
    private val voice by lazy { VoiceFlow.get(this) }
    private val listener: (String) -> Unit = { line -> runOnUiThread { appendLog(line) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(48, 148, 48, 96)
        }

        orb = HudView(this).apply {
            animate = intent.getStringExtra("freeze") != "1"
            anim = when (intent.getStringExtra("anim")) {
                "wave" -> HudView.Anim.WAVE
                "fft" -> HudView.Anim.FFT
                "flat" -> HudView.Anim.FLAT
                "orb" -> HudView.Anim.ORB
                "liquid" -> HudView.Anim.LIQUID
                else -> HudView.Anim.ORB
            }
            palette = when (intent.getStringExtra("hud")) {
                "red" -> HudView.Palette.RED
                "warm" -> HudView.Palette.WARM
                else -> HudView.Palette.CYAN
            }
        }
        clock = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#9BA1A6"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }
        logView = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.DKGRAY)
            setTypeface(Typeface.MONOSPACE)
            gravity = Gravity.CENTER
            setPadding(0, 48, 0, 0)
        }

        val center = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(orb, LinearLayout.LayoutParams((310 * resources.displayMetrics.density).toInt(), (310 * resources.displayMetrics.density).toInt()))
        }
        root.addView(clock)
        root.addView(center, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(logView)
        if (BuildConfig.DEBUG) root.addView(textInput())
        setContentView(root)
        Diag.init(this)
        immersive()

        orb.onCenterTap = { if (!flowActive) toggle() }
        orb.onCenterLongPress = {
            if (!flowActive) startActivity(Intent(this, SettingsActivity::class.java))
        }

        // todo pasa por WakeLog: un solo sitio escribe el archivo y la pantalla
        voice.onLine = { WakeLog.add(it) }
        voice.brain.status = { WakeLog.add(it) }
        voice.onFlowStart = {
            flowActive = true
            pauseWake()
        }
        voice.onFlowEnd = {
            flowActive = false
            if (Prefs.listening(this)) startWake()
        }
        // el wake tiene que despertar la app aunque esté en segundo plano
        WakeSignal.listener = { runOnUiThread { voice.handle() } }
        voice.brain.load()
        Thread {
            com.nexus.voice.local.ModelStore.ensure(this) { line -> WakeLog.add(line) }
        }.start()
        intent?.getStringExtra("cmd")?.let { voice.runText(it) }
        intent?.getStringExtra("sttwav")?.let { path ->
            val ear = when (intent.getStringExtra("ear")) {
                "kroko" -> false
                "moonshine" -> true
                else -> null
            }
            voice.benchWav(path, ear) { text, ms -> runOnUiThread { WakeLog.add("wav: $text (${ms} ms)") } }
        }
        intent?.getStringExtra("wav")?.let {
            startForegroundService(Intent(this, WakeWordService::class.java).putExtra("wav", it))
        }
        intent?.getStringExtra("dump")?.let {
            startForegroundService(Intent(this, WakeWordService::class.java).putExtra("dump", it))
        }
        intent?.getStringExtra("tcp")?.let {
            startForegroundService(Intent(this, WakeWordService::class.java).putExtra("tcp", it))
        }

        intent?.getStringExtra("bench")?.let { what ->
            when (what) {
                "tts" -> benchTts()
                "stt" -> voice.benchStt { lines -> runOnUiThread { lines.forEach { WakeLog.add(it) } } }
                "moon" -> voice.benchMoonshine { lines ->
                    runOnUiThread {
                        WakeLog.add("bench moon: ${lines.size} líneas")
                        lines.forEach { WakeLog.add(it) }
                    }
                }
                "wake" -> voice.handle()
            }
        }
        if (!Prefs.benchDone(this)) {
            Prefs.setBenchDone(this)
            benchTts()
        }

        if (!Prefs.onboarded(this)) {
            startActivity(Intent(this, com.nexus.voice.onboarding.OnboardingActivity::class.java))
        } else if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // permiso perdido: se vuelve a pedir aquí, sin pasar por el wizard
            requestPermissions(
                buildList {
                    add(android.Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.POST_NOTIFICATIONS)
                }.toTypedArray(),
                1,
            )
        }
    }

    private val homeTick = object : Runnable {
        override fun run() {
            refreshHome()
            window.decorView.postDelayed(this, 5000)
        }
    }

    override fun onResume() {
        super.onResume()
        Ui.activity = this
        homeTick.run()
        WakeLog.observe(listener)
        // la escucha arranca sola: no depende de recordar un toque
        if (Prefs.listening(this) && !listening && !flowActive) startWake()
    }

    override fun onPause() {
        if (Ui.activity === this) Ui.activity = null
        window.decorView.removeCallbacks(homeTick)
        WakeLog.stop(listener)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("cmd")?.let { voice.runText(it) }
        intent.getStringExtra("sttwav")?.let { path ->
            val ear = when (intent.getStringExtra("ear")) {
                "kroko" -> false
                "moonshine" -> true
                else -> null
            }
            voice.benchWav(path, ear) { text, ms -> runOnUiThread { WakeLog.add("wav: $text (${ms} ms)") } }
        }
        intent.getStringExtra("bench")?.let { what ->
            when (what) {
                "tts" -> benchTts()
                "stt" -> voice.benchStt { lines -> runOnUiThread { lines.forEach { WakeLog.add(it) } } }
                "moon" -> voice.benchMoonshine { lines ->
                    runOnUiThread {
                        WakeLog.add("bench moon: ${lines.size} líneas")
                        lines.forEach { WakeLog.add(it) }
                    }
                }
                "wake" -> voice.handle()
            }
        }
    }

    override fun onDestroy() {
        WakeSignal.listener = null
        super.onDestroy()
    }

    private fun toggle() {
        if (Prefs.listening(this)) {
            Prefs.setListening(this, false)
            stopWake()
            android.widget.Toast.makeText(this, "parado", android.widget.Toast.LENGTH_SHORT).show()
        } else {
            Prefs.setListening(this, true)
            if (!startWake()) {
                android.widget.Toast.makeText(this, "sin permiso de micrófono", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            android.widget.Toast.makeText(this, "escuchando…", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** Devuelve false si falta el permiso de micrófono. */
    private fun startWake(): Boolean {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return false
        return try {
            startForegroundService(
                Intent(this, WakeWordService::class.java).putExtra("action", "resume")
            )
            listening = true
            orb.active = true
            true
        } catch (e: Exception) {
            WakeLog.add("no pude escuchar: ${e.message}")
            false
        }
    }

    /** Suelta el micrófono para el turno de voz sin descargar los modelos del wake. */
    private fun pauseWake() {
        if (!listening) return
        // el servicio queda vivo para que el STT tenga micrófono con la pantalla apagada
        startForegroundService(Intent(this, WakeWordService::class.java).putExtra("action", "pause"))
        listening = false
        orb.active = false
    }

    private fun stopWake() {
        stopService(Intent(this, WakeWordService::class.java))
        listening = false
        orb.active = false
    }

    /** Banco de pruebas de la voz propia: carga, RTF y primer trozo. */
    private fun benchTts() {
        val phrases = listOf(
            "Listo, abrí WhatsApp.",
            "El mensaje ya se envió a mamá, y la batería está en sesenta y dos por ciento.",
            "No encontré un contacto con ese nombre. Si quieres, dime el número completo y lo intento otra vez, o puedo buscar la aplicación en la lista de instaladas.",
        )
        voice.benchTts(phrases) { lines -> runOnUiThread { lines.forEach { appendLog(it) } } }
    }

    /** Debug only: same path as speech, skips STT so the router can be tested without a mic. */
    /** Batería, red y notificaciones activas. */
    private fun refreshHome() {
        val now = java.util.Date()
        clock.text = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(now) +
            "  ·  " +
            java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(now)

        val percent = com.nexus.voice.local.DeviceStatus.battery(this)
        orb.battery = if (percent >= 0) percent else 0
        orb.notifs = com.nexus.voice.notify.NotifyStore.snapshot().size
        orb.cpu = com.nexus.voice.local.SysStats.cpu()
        orb.ram = com.nexus.voice.local.SysStats.ram(this)
        orb.disk = com.nexus.voice.local.SysStats.disk()
        val am = getSystemService(android.media.AudioManager::class.java)
        orb.media = if (am != null && am.isMusicActive) {
            am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() /
                am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        } else {
            0f
        }
    }

    /** Pantalla completa: sin barra de estado ni de navegación, se muestran al deslizar. */
    private fun immersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                hide(android.view.WindowInsets.Type.systemBars())
                systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    private fun textInput(): View {
        val input = EditText(this).apply {
            hint = "escribe un comando"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, _, _ -> sendText(this); true }
            setOnKeyListener { _, code, event ->
                if (code == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN) {
                    sendText(this)
                    true
                } else false
            }
        }
        val send = TextView(this).apply {
            text = "→"
            textSize = 24f
            setTextColor(Color.parseColor("#4CE0B3"))
            setPadding(32, 0, 0, 0)
            setOnClickListener { sendText(input) }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 24, 0, 0)
            addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(send)
        }
    }

    private fun sendText(input: EditText) {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        voice.runText(text)
    }

    /** Solo pantalla: el archivo lo escribe WakeLog, un único punto. */
    private fun appendLog(line: String) {
        val lines = (logView.text.toString().split("\n") + line).filter { it.isNotBlank() }
        logView.text = lines.takeLast(8).joinToString("\n")
    }
}
