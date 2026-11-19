package com.nexus.voice.onboarding

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nexus.voice.HudView
import com.nexus.voice.Prefs
import com.nexus.voice.StyledActivity
import com.nexus.voice.local.Downloads
import com.nexus.voice.local.PermissionAsk
import kotlin.math.abs

/**
 * Primer arranque. Una página por idea, se avanza deslizando o con el botón.
 * Bloquea hasta tener los tres paquetes descargados.
 */
class OnboardingActivity : StyledActivity() {

    private lateinit var sectionView: TextView
    private lateinit var brandView: TextView
    private lateinit var stage: FrameLayout
    private lateinit var dots: TextView
    private lateinit var nextButton: Button
    private lateinit var barFill: View
    private lateinit var barRest: View

    private var page = 0
    private var pages: List<Pair<String, () -> View>> = emptyList()

    private val caps = listOf(
        "Habla y listo" to "Di \"ivy\" y habla normal. Entiende español e inglés, sin abrir apps ni escribir.",
        "Abre apps" to "\"abre WhatsApp\", \"lanza la cámara\", \"abre ajustes\".",
        "Lee avisos" to "\"¿qué llegó?\" y te cuenta lo último. Nunca habla de avisos si no se lo pides.",
        "Cámara y linterna" to "\"toma una foto\", \"prende la linterna\", \"apaga la linterna\".",
        "Ajustes del teléfono" to "Rotación automática, brillo, brillo automático.",
        "Mensajes" to "\"responde a mamá que llego tarde\". Contesta desde la notificación o te deja el mensaje listo, y siempre confirma.",
        "Datos y preguntas" to "Batería, wifi, hora y fecha sin internet. Lo que no es local lo resuelve el modelo.",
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

    private val downloadTick = object : Runnable {
        override fun run() {
            refreshDownloads()
            main.postDelayed(this, 500)
        }
    }

    private inner class SwipeFrame(context: Context) : FrameLayout(context) {
        private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                if (abs(vx) < 250 || abs(vx) < abs(vy)) return false
                goTo(if (vx < 0) page + 1 else page - 1)
                return true
            }
        })

        // observa sin robar: los botones y el scroll vertical siguen funcionando
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            gestures.onTouchEvent(ev)
            return false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.setOnboarded(this)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(56, 96, 56, 72)
        }

        pages = buildPages()

        brandView = TextView(this).apply {
            text = "Ivy"
            textSize = 34f
            setTypeface(null, Typeface.BOLD)
            setTextColor(HudView.Palette.CYAN.alt)
        }
        sectionView = TextView(this).apply {
            textSize = 22f
            setTextColor(Color.parseColor("#9BA1A6"))
            gravity = Gravity.END
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(brandView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(sectionView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            setPadding(0, 0, 0, 10)
        })

        // barra dibujada a mano: pista opaca + relleno cyan, el tint del tema no pinta el fondo
        barFill = View(this).apply { setBackgroundColor(HudView.Palette.CYAN.alt) }
        barRest = View(this).apply { setBackgroundColor(Color.parseColor("#1B4A5A")) }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(barFill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))
            addView(barRest, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 8))

        stage = SwipeFrame(this)
        root.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        dots = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(HudView.Palette.CYAN.alt)
            setPadding(0, 12, 0, 12)
        }
        root.addView(dots)

        nextButton = button("Siguiente") {
            if (page == pages.lastIndex) {
                if (downloadsDone()) finish()
            } else {
                goTo(page + 1)
            }
        }
        root.addView(nextButton)

        setContentView(root)

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { back() }
        }
        goTo(0)
    }

    // ---------------------------------------------------------------- páginas

    private fun buildPages(): List<Pair<String, () -> View>> {
        val list = mutableListOf<Pair<String, () -> View>>()
        caps.forEach { (heading, text) -> list.add("Acciones" to { textPage(heading, text) }) }
        tour.forEach { (focus, heading, text) -> list.add("Monitoreo" to { hudPage(focus, heading, text) }) }
        permissionPages().forEach { list.add("Permisos" to it) }
        return list
    }

    private fun goTo(index: Int) {
        val target = index.coerceIn(0, pages.lastIndex)
        val back = target < page
        page = target
        val (sectionName, build) = pages[page]
        sectionView.text = sectionName
        stage.removeAllViews()

        val body = ScrollView(this).apply { isFillViewport = true; addView(build()) }
        stage.addView(body)
        // entrada desde el lado del gesto
        body.translationX = if (back) -resources.displayMetrics.widthPixels * 0.25f
        else resources.displayMetrics.widthPixels * 0.25f
        body.animate().translationX(0f).setDuration(180).start()

        dots.text = (pages.indices).joinToString(" ") { if (it == page) "●" else "○" }
        nextButton.text = if (page == pages.lastIndex) "Empezar a usar Ivy" else "Siguiente"
        refreshDownloads()
    }

    private fun heading(t: String) = TextView(this).apply {
        text = t
        textSize = 26f
        setTypeface(null, Typeface.BOLD)
        setTextColor(HudView.Palette.CYAN.alt)
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, 20)
    }

    private fun textPage(heading: String, text: String): View {
        val box = column().apply { gravity = Gravity.CENTER }
        box.addView(this.heading(heading))
        box.addView(para(text, 17f, Color.WHITE))
        return box
    }

    private fun hudPage(focus: HudView.Focus, heading: String, text: String): View {
        val box = column().apply { gravity = Gravity.CENTER }
        box.addView(HudView(this).apply {
            dimOthers = true
            this.focus = focus
            battery = com.nexus.voice.local.DeviceStatus.battery(this@OnboardingActivity).coerceAtLeast(0)
            notifs = com.nexus.voice.notify.NotifyStore.snapshot().size
            cpu = 62
            ram = 48
            disk = 71
            media = 0.55f
            net = 25f
        }, LinearLayout.LayoutParams(
            (250 * resources.displayMetrics.density).toInt(),
            (250 * resources.displayMetrics.density).toInt(),
        ).apply { gravity = Gravity.CENTER_HORIZONTAL })
        box.addView(this.heading(heading))
        box.addView(para(text, 15f, Color.parseColor("#C8CDD2")))
        return box
    }

    private fun permissionPages(): List<() -> View> {
        val pages = mutableListOf<() -> View>()

        pages.add {
            permPage(
                "Micrófono",
                "Escuchar la palabra de activación y tus comandos.",
                PermissionAsk.has(this, android.Manifest.permission.RECORD_AUDIO),
            ) {
                requestPermissions(
                    buildList {
                        add(android.Manifest.permission.RECORD_AUDIO)
                        if (android.os.Build.VERSION.SDK_INT >= 33) {
                            add(android.Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.toTypedArray(), 1,
                )
            }
        }

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            pages.add {
                permPage(
                    "Notificaciones",
                    "Mostrar el aviso del servicio de micrófono.",
                    PermissionAsk.has(this, android.Manifest.permission.POST_NOTIFICATIONS),
                ) {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
                }
            }
        }

        pages.add {
            permPage(
                "Leer notificaciones",
                "Para contarte qué llegó cuando se lo pidas y para responder desde la notificación.",
                listenerEnabled(),
            ) {
                startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        pages.add {
            val power = getSystemService(android.os.PowerManager::class.java)
            permPage(
                "Segundo plano",
                "Samsung: Ajustes → Batería → Límites de uso en segundo plano, y quita Ivy de \"Apps en suspensión\". Sin esto el sistema corta el micrófono.",
                power?.isIgnoringBatteryOptimizations(packageName) == true,
            ) {
                try {
                    startActivity(Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:$packageName"),
                    ))
                } catch (e: Exception) {
                    startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }

        pages.add {
            permPage(
                "Cambiar ajustes",
                "Para la rotación automática. El sistema pide confirmarlo en la pantalla siguiente.",
                android.provider.Settings.System.canWrite(this),
            ) {
                try {
                    startActivity(Intent(
                        android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        android.net.Uri.parse("package:$packageName"),
                    ))
                } catch (e: Exception) {
                    startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                }
            }
        }

        pages.add {
            permPage(
                "Pantalla de inicio",
                "Opcional por ahora. Sin esto Ivy funciona igual, solo que no reemplaza al launcher: lo abres como una app.",
                isDefaultLauncher(),
            ) {
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val rm = getSystemService(android.app.role.RoleManager::class.java)
                    if (rm != null) startActivityForResult(
                        rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), 10,
                    )
                } else {
                    startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS))
                }
            }
        }

        return pages
    }

    private fun permPage(name: String, detail: String, granted: Boolean, action: () -> Unit): View {
        val box = column().apply { gravity = Gravity.CENTER }
        box.addView(this.heading(name))
        box.addView(para(
            if (granted) "Concedido." else "Falta concederlo.",
            15f, if (granted) Color.parseColor("#30A46C") else Color.parseColor("#9BA1A6"),
        ))
        box.addView(para(detail, 15f, Color.parseColor("#C8CDD2")))
        if (!granted) box.addView(button("Dar permiso") { action() })
        return box
    }

    // ---------------------------------------------------------------- descarga

    private fun downloadsDone(): Boolean {
        val voz = if (Prefs.voiceMujer(this)) "tts-mujer" else "tts"
        return Downloads.ready(this, "") && Downloads.ready(this, voz) &&
            com.nexus.voice.voice.VoiceFlow.earInstalled(this)
    }

    private fun refreshDownloads() {
        val voz = if (Prefs.voiceMujer(this)) "tts-mujer" else "tts"
        val listos = listOf(
            Downloads.ready(this, ""),
            Downloads.ready(this, voz),
            com.nexus.voice.voice.VoiceFlow.earInstalled(this),
        ).count { it }
        val done = listos == 3
        val parcial = Downloads.State.percent.coerceIn(0, 100) / 100f
        val fraccion = if (done) 1f else ((listos + parcial) / 3f).coerceIn(0f, 1f)
        barFill.layoutParams = (barFill.layoutParams as LinearLayout.LayoutParams)
            .apply { weight = fraccion }
        barRest.layoutParams = (barRest.layoutParams as LinearLayout.LayoutParams)
            .apply { weight = 1f - fraccion }
        if (page == pages.lastIndex) nextButton.isEnabled = done
    }

    // ---------------------------------------------------------------- ciclo

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        goTo(page)   // refresca el estado del permiso
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        goTo(page)
    }

    override fun onResume() {
        super.onResume()
        goTo(page)
        main.removeCallbacks(downloadTick)
        main.postDelayed(downloadTick, 300)
    }

    override fun onPause() {
        main.removeCallbacks(downloadTick)
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacks(downloadTick)
        super.onDestroy()
    }

    /** Atrás retrocede una página; solo cierra al final y con todo descargado. */
    private fun back() {
        if (page > 0) goTo(page - 1) else if (downloadsDone()) finish()
    }

    @Deprecated("bloqueo intencional durante la primera descarga")
    override fun onBackPressed() = back()
}
