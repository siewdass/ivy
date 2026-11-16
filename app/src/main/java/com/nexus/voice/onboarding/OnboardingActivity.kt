package com.nexus.voice.onboarding

import android.app.Activity
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nexus.voice.HudView
import com.nexus.voice.Prefs

/** Primer arranque: qué es Ivy, permisos reales y tour del HUD. */
class OnboardingActivity : Activity() {

    private val main = Handler(Looper.getMainLooper())
    private lateinit var body: FrameLayout
    private var tabs: List<TextView> = emptyList()
    private var tab = 0

    private var tourHud: HudView? = null
    private var tourText: TextView? = null
    private var tourStep = 0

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // visto queda marcado al abrir: si el sistema relanza el HOME mientras se
        // cambia el launcher por defecto, no se apila un segundo wizard
        val seen = Prefs.onboarded(this)
        Prefs.setOnboarded(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(56, 96, 56, 48)
        }
        tabs = listOf("Qué es Ivy", "Permisos", "El HUD").mapIndexed { i, label ->
            TextView(this).apply {
                text = label
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(0, 24, 0, 24)
                setOnClickListener { show(i) }
            }
        }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            tabs.forEach { addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        body = FrameLayout(this)
        root.addView(tabBar)
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        show(if (seen) 1 else 0)   // al reabrirlo (pulsación larga) cae en Permisos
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
            0 -> about()
            1 -> permissions()
            else -> hudTour()
        }
        body.addView(ScrollView(this).apply { isFillViewport = true; addView(section) })
        if (index == 2) main.postDelayed(tourTick, 3500)
    }

    private fun about(): View {
        val box = column()
        box.addView(title("Ivy"))
        box.addView(para(
            "Tu pantalla de inicio por voz. No hay apps que buscar ni chat que abrir: hablas y hace la acción.",
            18f, Color.WHITE))
        box.addView(para(
            "Abre apps, lee notificaciones, toma fotos, dice batería y red. Es bilingüe: entiende español e inglés.",
            15f, Color.parseColor("#9BA1A6")))
        box.addView(para(
            "Las acciones rápidas funcionan sin internet. Solo las peticiones que no son locales pasan por el modelo.",
            15f, Color.parseColor("#9BA1A6")))
        box.addView(para(
            "Para hablar: toca la pantalla o di la palabra de activación.",
            15f, Color.parseColor("#9BA1A6")))
        box.addView(para("Voz", 15f, Color.parseColor("#9BA1A6")))
        val mujer = Prefs.voiceMujer(this)
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(button(if (mujer) "Mujer ✓" else "Mujer") { setVoice(true) })
            addView(button(if (!mujer) "Hombre ✓" else "Hombre") { setVoice(false) })
        })
        box.addView(button("Continuar") { show(1) })
        return box
    }

    private fun setVoice(mujer: Boolean) {
        Prefs.setVoiceMujer(this, mujer)
        show(0)
        Thread { com.nexus.voice.voice.VoiceFlow.get(this).syncVoice() }.start()
    }

    private fun permissions(): View {
        val box = column()
        box.addView(title("Permisos"))
        box.addView(para("Ivy necesita estos permisos para funcionar. Puedes cambiarlos después manteniendo pulsado el HUD.",
            15f, Color.parseColor("#9BA1A6")))

        val mic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        box.addView(permRow("Micrófono", "Escuchar la palabra de activación y tus comandos.", mic) {
            requestPermissions(
                buildList {
                    add(android.Manifest.permission.RECORD_AUDIO)
                    if (Build.VERSION.SDK_INT >= 33) add(android.Manifest.permission.POST_NOTIFICATIONS)
                }.toTypedArray(), 1,
            )
        })

        if (Build.VERSION.SDK_INT >= 33) {
            val post = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            box.addView(permRow("Notificaciones", "Mostrar el aviso del servicio de micrófono.", post) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
            })
        }

        val listener = listenerEnabled()
        box.addView(permRow("Leer notificaciones", "Para contarte qué llegó cuando se lo pidas.", listener) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })

        val power = getSystemService(android.os.PowerManager::class.java)
        val free = power?.isIgnoringBatteryOptimizations(packageName) == true
        box.addView(permRow(
            "Segundo plano",
            "Samsung: Ajustes → Batería → Límites de uso en segundo plano, y quita Ivy de \"Apps en suspensión\". Sin esto el sistema corta el micrófono.",
            free,
        ) {
            try {
                startActivity(Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:$packageName"),
                ))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        })

        val writeSettings = android.provider.Settings.System.canWrite(this)
        box.addView(permRow(
            "Cambiar ajustes",
            "Para la rotación automática. El sistema pide confirmarlo en la pantalla siguiente.",
            writeSettings,
        ) {
            try {
                startActivity(Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    android.net.Uri.parse("package:$packageName"),
                ))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        })

        val launcher = isDefaultLauncher()
        box.addView(permRow("Pantalla de inicio", "Ivy reemplaza el launcher. Vuelves al sistema cuando quieras.", launcher) {
            if (Build.VERSION.SDK_INT >= 29) {
                val rm = getSystemService(RoleManager::class.java)
                // el sistema saca el paquete solicitante del resultado, no del intent
                if (rm != null) startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 10)
            } else {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            }
        })

        box.addView(button("Compartir registros") { shareLogs() })
        box.addView(button("Siguiente: el HUD") { show(2) })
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
            setOnClickListener {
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
        box.addView(button("Listo, empezar") { done() })
        return box
    }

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

    // ---------------------------------------------------------------- piezas

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, 32, 0, 0)
    }

    private fun shareLogs() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Registros de Ivy")
            putExtra(Intent.EXTRA_TEXT, com.nexus.voice.Diag.text(this@OnboardingActivity))
        }
        startActivity(Intent.createChooser(send, "Compartir registros"))
    }

    private fun title(t: String) = TextView(this).apply {
        text = t
        textSize = 26f
        setTextColor(HudView.Palette.CYAN.alt)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, 0, 0, 24)
    }

    private fun para(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.25f)
        setPadding(0, 12, 0, 12)
        gravity = Gravity.CENTER
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setTextColor(HudView.Palette.CYAN.alt)
        backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#12262E"))
        setOnClickListener { onClick() }
        setPadding(32, 16, 32, 16)
    }

    private fun permRow(title: String, detail: String, granted: Boolean, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 14, 0, 14)
        addView(TextView(this@OnboardingActivity).apply {
            text = title
            textSize = 16f
            setTextColor(if (granted) Color.parseColor("#30A46C") else Color.WHITE)
        })
        addView(TextView(this@OnboardingActivity).apply {
            text = detail
            textSize = 13f
            setTextColor(Color.parseColor("#9BA1A6"))
        })
        if (!granted) addView(Button(this@OnboardingActivity).apply {
            text = "Dar permiso"
            setTextColor(HudView.Palette.CYAN.alt)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#12262E"))
            setOnClickListener { action() }
        })
    }

    // ---------------------------------------------------------------- permisos

    private fun listenerEnabled(): Boolean {
        val nm = getSystemService(NotificationManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= 27) {
            nm.isNotificationListenerAccessGranted(
                android.content.ComponentName(this, com.nexus.voice.notify.NotifyService::class.java),
            )
        } else {
            Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
                ?.contains(packageName) == true
        }
    }

    private fun isDefaultLauncher(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            return rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME)
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName == packageName
    }

    private fun done() {
        Prefs.setOnboarded(this)
        finish()
    }

    // ---------------------------------------------------------------- ciclo

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (tab == 1) show(1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (tab == 1) show(1)
    }

    override fun onResume() {
        super.onResume()
        if (tab == 1) show(1)          // volvemos de Ajustes: refresca los estados
        if (tab == 2) {
            tourHud?.animate = true
            tourHud?.invalidate()
            main.removeCallbacks(tourTick)
            main.postDelayed(tourTick, 3500)
        }
    }

    override fun onPause() {
        main.removeCallbacks(tourTick)
        tourHud?.animate = false
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacks(tourTick)
        super.onDestroy()
    }
}
