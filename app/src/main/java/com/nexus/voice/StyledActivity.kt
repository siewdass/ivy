package com.nexus.voice

import android.app.Activity
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Piezas visuales y filas de permisos que comparten el wizard y los ajustes. */
abstract class StyledActivity : Activity() {

    protected val main = Handler(Looper.getMainLooper())

    protected fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, 32, 0, 0)
    }

    protected fun title(t: String) = TextView(this).apply {
        text = t
        textSize = 26f
        setTextColor(HudView.Palette.CYAN.alt)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, 0, 0, 24)
    }

    protected fun para(t: String, size: Float, color: Int) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.25f)
        setPadding(0, 12, 0, 12)
        gravity = Gravity.CENTER
    }

    protected fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setTextColor(HudView.Palette.CYAN.alt)
        backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#12262E"))
        setOnClickListener { onClick() }
        setPadding(32, 16, 32, 16)
    }

    protected fun permRow(
        title: String,
        detail: String,
        granted: Boolean,
        actionLabel: String = "Dar permiso",
        action: () -> Unit,
    ) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 14, 0, 14)
            addView(TextView(this@StyledActivity).apply {
                text = title
                textSize = 16f
                setTextColor(if (granted) Color.parseColor("#30A46C") else Color.WHITE)
            })
            addView(TextView(this@StyledActivity).apply {
                text = detail
                textSize = 13f
                setTextColor(Color.parseColor("#9BA1A6"))
            })
            if (!granted) addView(Button(this@StyledActivity).apply {
                text = actionLabel
                setTextColor(HudView.Palette.CYAN.alt)
                backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#12262E"))
                setOnClickListener { action() }
            })
        }

    protected fun shareLogs() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Registros de Ivy")
            putExtra(Intent.EXTRA_TEXT, Diag.text(this@StyledActivity))
        }
        startActivity(Intent.createChooser(send, "Compartir registros"))
    }

    protected fun listenerEnabled(): Boolean {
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

    protected fun screenshotsEnabled(): Boolean =
        android.provider.Settings.Secure.getString(
            contentResolver, "enabled_accessibility_services",
        )?.contains("ScreenshotService") == true

    protected fun isDefaultLauncher(): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            return rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME)
        }
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName == packageName
    }

    /** Filas comunes: micrófono, notificaciones, lectura de avisos, batería y ajustes. */
    protected fun addPermissionRows(box: LinearLayout) {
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

        box.addView(permRow("Leer notificaciones", "Para contarte qué llegó cuando se lo pidas.",
            listenerEnabled()) {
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

        box.addView(permRow(
            "Capturas de pantalla",
            "Para tomar capturas por voz. Se activa en Accesibilidad; Ivy no lee lo que hay en pantalla.",
            screenshotsEnabled(),
        ) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        })

        box.addView(permRow(
            "Cambiar ajustes",
            "Para la rotación automática. El sistema pide confirmarlo en la pantalla siguiente.",
            android.provider.Settings.System.canWrite(this),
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
    }

    /** Primer arranque: convertir a Ivy en la pantalla de inicio. */
    protected fun homeRoleRow() = permRow(
        "Pantalla de inicio",
        "Ivy reemplaza el launcher. Vuelves al sistema cuando quieras.",
        isDefaultLauncher(),
        actionLabel = "Dar permiso",
    ) {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            // el sistema saca el paquete solicitante del resultado, no del intent
            if (rm != null) startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 10)
        } else {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        }
    }

    /** Ajustes: salir de Ivy y elegir otro inicio. Una app no puede quitarse el rol sola. */
    protected fun changeLauncherRow() = permRow(
        "Cambiar de launcher",
        "Abre el selector del sistema para elegir otra pantalla de inicio.",
        false,
        actionLabel = "Abrir ajustes del sistema",
    ) {
        startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
    }

    protected fun blank(space: Int) = TextView(this).apply { setPadding(0, space, 0, 0) }

    protected fun lp() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    )
}
