package com.nexus.voice.onboarding

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.nexus.voice.HudView
import com.nexus.voice.Prefs
import com.nexus.voice.StyledActivity
import com.nexus.voice.local.Downloads
import kotlin.math.roundToInt

/** Primer arranque: qué puede hacer Ivy, el HUD y permisos. Se muestra una sola vez. */
class OnboardingActivity : StyledActivity() {

    private lateinit var body: FrameLayout
    private var tabs: List<TextView> = emptyList()
    private var tab = 0

    private var tourHud: HudView? = null
    private var tourText: TextView? = null
    private var tourStep = 0

    private var bar: ProgressBar? = null
    private var barLabel: TextView? = null
    private var startButton: Button? = null

    private val caps = listOf(
        "Habla y listo" to "Di \"ivy\" y habla normal. Entiende español e inglés, sin abrir apps ni escribir.",
        "Abre apps" to "\"abre WhatsApp\", \"lanza la cámara\", \"abre ajustes\".",
        "Lee avisos" to "\"¿qué llegó?\" y te cuenta lo último. Nunca habla de avisos si no se lo pides.",
        "Cámara y linterna" to "\"toma una foto\", \"prende la linterna\", \"apaga la linterna\".",
        "Ajustes del teléfono" to "Rotación automática, brillo, brillo automático.",
        "Mensajes" to "\"manda un mensaje a mamá que llego tarde\". Siempre confirma antes de enviar.",
        "Datos y preguntas" to "Batería, wifi y hora sin internet. Lo que no es local lo resuelve el modelo.",
    )

    private val tour = listOf(
        Triple(HudView.Focus.BATTERY, "Batería",
            "Arco fino arriba a la derecha. Verde con carga, ámbar por debajo de 35%, rojo por debajo de 15%."),
        Triple(HudView.Focus.NOTIFS, "Notificaciones",
            "Guiones azules, siempre en el lado opuesto a la batería. Cada guion es una notificación."),
        Triple(HudView.Focus.CLOCK, "Reloj",
            "Tres agujas cian: hora, minuto y segundo. Las 60 marcas marcan los minutos."),
        Triple(HudView.Focus.RESOURCES, "CPU, RAM y disco",
            "Tres anillos que giran. El color dice el recurso: rojo CPU, violeta RAM, ámbar disco. El largo es cuánto está usado."),
        Triple(HudView.Focus.LIQUID, "Internet",
            "El líquido del centro gira más rápido cuanto más tráfico hay, y vibra mientras el agente escucha o piensa."),
        Triple(HudView.Focus.BARS, "Audio",
            "Barras rosas arriba: lo que se está reproduciendo. Barras limas abajo: tu micrófono."),
    )

    private val tourTick = object : Runnable {
        override fun run() {
            if (tourHud == null) return
            tourStep = (tourStep + 1) % tour.size
            applyTourStep()
            refreshTourData()
            main.postDelayed(this, 3500)
        }
    }

    private val downloadTick = object : Runnable {
        override fun run() {
            refreshDownloads()
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // visto queda marcado al abrir: si el sistema relanza el HOME mientras se
        // cambia el launcher por defecto, no se apila un segundo wizard
        Prefs.setOnboarded(this)
        // la descarga no debe cortarse por apagar la pantalla
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(56, 96, 56, 96)
        }
        tabs = listOf("Qué puede hacer", "El HUD", "Permisos").mapIndexed { i, label ->
            TextView(this).apply {
                text = label
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, 24, 0, 24)
                setOnClickListener { show(i) }
            }
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            tabs.forEach { addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        })
        body = FrameLayout(this)
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // descarga global: arranca sola y se ve en todas las pestañas
        barLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#9BA1A6"))
            gravity = Gravity.CENTER
        }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        root.addView(barLabel)
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 8))

        setContentView(root)
        // Android 15+ con predictive back no llama onBackPressed: hay que registrar el callback
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { if (downloadsDone()) finish() }
        }
        show(0)
    }

    // ---------------------------------------------------------------- secciones

    private fun show(index: Int) {
        tab = index
        main.removeCallbacks(tourTick)
        tourHud = null
        tourText = null
        tabs.forEachIndexed { i, v ->
            v.setTextColor(if (i == index) HudView.Palette.CYAN.alt else Color.parseColor("#6B7280"))
            v.setTypeface(null, if (i == index) Typeface.BOLD else Typeface.NORMAL)
        }
        body.removeAllViews()
        val section = when (index) {
            0 -> capabilities()
            1 -> hudTour()
            else -> permissions()
        }
        body.addView(ScrollView(this).apply { isFillViewport = true; addView(section) })
        if (index == 1) main.postDelayed(tourTick, 3500)
        refreshDownloads()
    }

    private fun capabilities(): View {
        val box = column()
        box.addView(title("Ivy"))
        box.addView(para(
            "Tu pantalla de inicio por voz. Nada que buscar: hablas y hace la acción.",
            18f, Color.WHITE,
        ))

        val cardWidth = (resources.displayMetrics.widthPixels * 0.76f).toInt()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        caps.forEach { (heading, text) ->
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20, 16, 20, 16)
                addView(TextView(this@OnboardingActivity).apply {
                    this.text = heading
                    textSize = 18f
                    setTextColor(HudView.Palette.CYAN.alt)
                    setTypeface(null, Typeface.BOLD)
                })
                addView(TextView(this@OnboardingActivity).apply {
                    this.text = text
                    textSize = 14f
                    setTextColor(Color.parseColor("#C8CDD2"))
                    setLineSpacing(0f, 1.25f)
                })
            }, LinearLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = 24
            })
        }
        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        box.addView(scroller, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        val dots = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(HudView.Palette.CYAN.alt)
            setPadding(0, 16, 0, 0)
        }
        fun paintDots(page: Int) {
            dots.text = (caps.indices).joinToString(" ") { if (it == page) "●" else "○" }
        }
        paintDots(0)
        scroller.setOnScrollChangeListener { _, x, _, _, _ ->
            paintDots((x.toFloat() / (cardWidth + 24)).roundToInt().coerceIn(0, caps.size - 1))
        }
        box.addView(dots)

        box.addView(para(
            "La palabra es \"ivy\". Cambiala en assets/wake.txt cuando quieras.",
            13f, Color.parseColor("#9BA1A6"),
        ))
        box.addView(button("Siguiente: el HUD") { show(1) })
        return box
    }

    private fun hudTour(): View {
        val box = column()
        val hud = HudView(this).apply {
            dimOthers = true
            battery = com.nexus.voice.local.DeviceStatus.battery(this@OnboardingActivity).coerceAtLeast(0)
            notifs = com.nexus.voice.notify.NotifyStore.snapshot().size
            cpu = 62
            ram = 48
            disk = 71
            media = 0.55f
            net = 25f
            onCenterTap = {
                tourStep = (tourStep + 1) % tour.size
                applyTourStep()
            }
        }
        tourHud = hud
        tourStep = 0
        box.addView(hud, LinearLayout.LayoutParams(
            (300 * resources.displayMetrics.density).toInt(),
            (300 * resources.displayMetrics.density).toInt(),
        ).apply { gravity = Gravity.CENTER_HORIZONTAL })
        tourText = para("", 15f, Color.WHITE).apply { gravity = Gravity.CENTER }
        box.addView(tourText)
        applyTourStep()
        box.addView(para(
            "Mantén pulsado el centro del HUD para abrir los ajustes.",
            13f, Color.parseColor("#9BA1A6"),
        ))
        box.addView(button("Siguiente: permisos") { show(2) })
        return box
    }

    private fun permissions(): View {
        val box = column()
        box.addView(title("Permisos"))
        box.addView(para(
            "Ivy necesita estos permisos para funcionar. Puedes cambiarlos después desde ajustes.",
            15f, Color.parseColor("#9BA1A6"),
        ))
        addPermissionRows(box)
        box.addView(homeRoleRow())

        box.addView(para(
            "Las descargas siguen solas aunque salgas del asistente.",
            13f, Color.parseColor("#9BA1A6"),
        ))
        startButton = button("Empezar a usar Ivy") { done() }.apply { isEnabled = false }
        box.addView(startButton)
        return box
    }

    /** Barra única: cuántos paquetes están listos y qué porcentaje lleva el actual. */
    private fun downloadsDone(): Boolean {
        val voz = if (Prefs.voiceMujer(this)) "tts-mujer" else "tts"
        return Downloads.ready(this, "") && Downloads.ready(this, voz) &&
            Downloads.ready(this, "stt")
    }

    private fun refreshDownloads() {
        val voz = if (Prefs.voiceMujer(this)) "tts-mujer" else "tts"
        val listos = listOf(
            Downloads.ready(this, ""),
            Downloads.ready(this, voz),
            Downloads.ready(this, "stt"),
        ).count { it }
        val current = Downloads.State.current
        val percent = Downloads.State.percent
        val done = listos == 3

        bar?.progress = if (done) 100 else (listos * 100 / 3)
        barLabel?.text = when {
            done -> "Todo descargado"
            current.isNotEmpty() -> "Descargando $current ${percent.coerceAtLeast(0)}%  ·  $listos de 3"
            else -> "Preparando descargas  ·  $listos de 3"
        }
        startButton?.isEnabled = done
    }

    // ---------------------------------------------------------------- tour

    private fun applyTourStep() {
        val (focus, heading, text) = tour[tourStep]
        tourHud?.focus = focus
        tourText?.text = "$heading\n$text"
    }

    private fun refreshTourData() {
        val hud = tourHud ?: return
        hud.battery = com.nexus.voice.local.DeviceStatus.battery(this).coerceAtLeast(0)
        hud.notifs = com.nexus.voice.notify.NotifyStore.snapshot().size
    }

    // ---------------------------------------------------------------- ciclo

    private fun done() {
        Prefs.setOnboarded(this)
        finish()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (tab == 2) show(2)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (tab == 2) show(2)
    }

    override fun onResume() {
        super.onResume()
        if (tab == 2) show(2)          // volvemos de Ajustes: refresca los estados
        if (tab == 1) {
            tourHud?.animate = true
            tourHud?.invalidate()
            main.removeCallbacks(tourTick)
            main.postDelayed(tourTick, 3500)
        }
        main.removeCallbacks(downloadTick)
        main.postDelayed(downloadTick, 300)
    }

    override fun onPause() {
        main.removeCallbacks(tourTick)
        main.removeCallbacks(downloadTick)
        tourHud?.animate = false
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacks(tourTick)
        main.removeCallbacks(downloadTick)
        super.onDestroy()
    }

    /** El wizard bloquea hasta tener los tres paquetes. */
    @Deprecated("bloqueo intencional durante la primera descarga")
    override fun onBackPressed() {
        if (downloadsDone()) super.onBackPressed()
    }
}
