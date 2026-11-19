package com.nexus.voice

import android.graphics.Color
import android.widget.LinearLayout
import android.widget.ScrollView

/** Ajustes del launcher: permisos, launcher, voz y registros. Pantalla completa. */
class SettingsActivity : StyledActivity() {

    private fun showContent() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(56, 96, 56, 96)
        }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(title("Ajustes"))
        body.addView(para(
            "Ivy ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            18f, Color.WHITE,
        ))
        body.addView(para(
            "Mantén pulsado el centro del HUD para volver acá.",
            13f, Color.parseColor("#9BA1A6"),
        ))

        body.addView(para("Permisos", 20f, HudView.Palette.CYAN.alt))
        addPermissionRows(body)
        body.addView(changeLauncherRow())

        body.addView(para("Voz", 20f, HudView.Palette.CYAN.alt))
        val mujer = Prefs.voiceMujer(this)
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            addView(button(if (mujer) "Mujer ✓" else "Mujer") { setVoice(true) })
            addView(button(if (!mujer) "Hombre ✓" else "Hombre") { setVoice(false) })
        })

        body.addView(para("Oído", 20f, HudView.Palette.CYAN.alt))
        val moon = Prefs.earMoonshine(this)
        body.addView(para(
            if (moon) "Moonshine: 32 MB, carga en menos de un segundo. Recomendado."
            else "Kroko: 114 MB, más pesado y más lento de cargar. Respaldo.",
            14f, Color.parseColor("#9BA1A6"),
        ))
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            addView(button(if (moon) "Moonshine ✓" else "Moonshine") { setEar(true) })
            addView(button(if (!moon) "Kroko ✓" else "Kroko") { setEar(false) })
        })

        body.addView(para("Registros", 20f, HudView.Palette.CYAN.alt))
        body.addView(button("Compartir registros") { shareLogs() })

        body.addView(blank(24))
        body.addView(button("Cerrar") { finish() })

        root.addView(ScrollView(this).apply { isFillViewport = true; addView(body) })
        setContentView(root)
    }

    private fun setEar(moon: Boolean) {
        Prefs.setEarMoonshine(this, moon)
        showContent()
        com.nexus.voice.voice.VoiceFlow.get(this).syncEar()
    }

    private fun setVoice(mujer: Boolean) {
        Prefs.setVoiceMujer(this, mujer)
        showContent()
        Thread { com.nexus.voice.voice.VoiceFlow.get(this).syncVoice() }.start()
    }

    override fun onResume() {
        super.onResume()
        showContent()   // al volver de Ajustes del sistema refresca los estados
    }
}
