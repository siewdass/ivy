package com.nexus.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Mockup del HUD circular: batería/red/notificaciones como secciones del anillo,
 * barras de audio partidas (micrófono izquierda, voz derecha) y ondas que se expanden.
 */
class HudView(context: Context) : View(context) {

    enum class Anim { LIQUID, WAVE, FFT, FLAT, ORB }
    enum class Focus { ALL, BATTERY, NOTIFS, CLOCK, RESOURCES, LIQUID, BARS }

    enum class Palette(val main: Int, val alt: Int, val dim: Int) {
        CYAN(0xFF00CFFF.toInt(), 0xFF00FFF7.toInt(), 0xFF0B2B38.toInt()),
        RED(0xFFFF3C3C.toInt(), 0xFFFF8A3C.toInt(), 0xFF2E0A0A.toInt()),
        WARM(0xFFFFB27A.toInt(), 0xFF8FE3FF.toInt(), 0xFF2A1A12.toInt()),
    }

    var palette = Palette.CYAN
    var active = false
    var mic = 0f
    var tts = 0f
    var battery = 100
    var net = 0f        // Mbps reales
    var notifs = 0
    var cpu = -1
    var ram = -1
    var disk = -1
    var media = 0f   // reproducción (música/video), 0..1
    var animate = true
    var anim = Anim.ORB
    var focus = Focus.ALL
    var dimOthers = false   // solo el tour lo usa; el home queda igual

    /** Solo el centro del orbe responde: el resto de la pantalla no hace nada. */
    var onCenterTap: (() -> Unit)? = null
    var onCenterLongPress: (() -> Unit)? = null

    private val gestures = android.view.GestureDetector(
        context,
        object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: android.view.MotionEvent): Boolean {
                onCenterTap?.invoke()
                return true
            }

            override fun onLongPress(e: android.view.MotionEvent) {
                onCenterLongPress?.invoke()
            }
        },
    )

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            val r = min(width, height) / 2f
            val dx = event.x - width / 2f
            val dy = event.y - height / 2f
            if (dx * dx + dy * dy > r * r * 0.32f) return false   // fuera del centro
        }
        isPressed = true
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP ||
            event.actionMasked == android.view.MotionEvent.ACTION_CANCEL
        ) isPressed = false
        // el detector no consume ACTION_DOWN, así que hay que devolver true igual
        gestures.onTouchEvent(event)
        return true
    }

    private val t0 = System.currentTimeMillis()
    private val MEDIA = 0xFFFF7AB8.toInt()
    private val MIC = 0xFFC6F04A.toInt()
    private val NOTIF = 0xFF4C8DFF.toInt()
    private var lastFrameMs = 0L
    private var orbAngle = 0f
    private var lastNetMs = 0L
    private var fade = 1f   // multiplicador de alpha de la capa que no está en foco
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val t = (System.currentTimeMillis() - t0) / 1000f
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f - 3f
        val k = r / 100f

        val spin = t * 7f
        // ambos tramos del mismo grosor que la aguja de la hora, y opuestos entre sí
        val arcW = 3.2f * k
        focusOn(Focus.BATTERY)
        dataArc(canvas, cx, cy, r * 0.975f, arcW, -128f + spin, 62f, battery / 100f, batteryColor(), Style.SOLID)
        focusOn(Focus.NOTIFS)
        dataArc(canvas, cx, cy, r * 0.975f, arcW, 57f + spin, 52f, (notifs / 6f).coerceIn(0.05f, 1f), NOTIF, Style.DASH)

        // tiempo entre frames, para la rotación del líquido
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastNetMs >= 1000) {
            lastNetMs = nowMs
            net = com.nexus.voice.local.SysStats.netMbps()
        }
        val dt = if (lastFrameMs == 0L) 0f else (nowMs - lastFrameMs) / 1000f
        lastFrameMs = nowMs

        // reloj: hora, minuto y segundo
        val cal = java.util.Calendar.getInstance()
        val sec = cal.get(java.util.Calendar.SECOND) + cal.get(java.util.Calendar.MILLISECOND) / 1000f
        val min = cal.get(java.util.Calendar.MINUTE) + sec / 60f
        val hour = cal.get(java.util.Calendar.HOUR) + min / 60f

        focusOn(Focus.CLOCK)
        // esfera: 60 marcas fijas, más largas cada 5
        stroke.color = tint(palette.alt, 140)
        for (i in 0 until 60) {
            val a = Math.toRadians(i * 6.0 - 90.0)
            val len = if (i % 5 == 0) 4.5f * k else 2.2f * k
            stroke.strokeWidth = if (i % 5 == 0) 1.6f * k else 1f * k
            val x1 = cx + cos(a).toFloat() * r * 0.845f
            val y1 = cy + sin(a).toFloat() * r * 0.845f
            canvas.drawLine(x1, y1, cx + cos(a).toFloat() * (r * 0.845f + len), cy + sin(a).toFloat() * (r * 0.845f + len), stroke)
        }
        // agujas: barritas que giran
        clockHand(canvas, cx, cy, r, k, hour * 30f, 0.760f, 3.2f, palette.alt)
        clockHand(canvas, cx, cy, r, k, min * 6f, 0.710f, 2.1f, palette.alt)
        clockHand(canvas, cx, cy, r, k, sec * 6f, 0.660f, 1.2f, palette.alt)

        focusOn(Focus.RESOURCES)
        // anillos de recursos: el tramo encendido es el valor, el resto queda tenue
        resourceRing(canvas, cx, cy, r * 0.36f, k, cpu, 0xFFE5484D.toInt(), -t * 22f)
        resourceRing(canvas, cx, cy, r * 0.44f, k, ram, 0xFFB388FF.toInt(), t * 16f)
        resourceRing(canvas, cx, cy, r * 0.52f, k, disk, 0xFFF5A524.toInt(), -t * 11f)

        // barras de audio: media izquierda = micrófono, media derecha = voz
        // barras: arriba reproducción (rosa), abajo micrófono (lima)
        focusOn(Focus.BARS)
        bars(canvas, cx, cy, r, k, t, 180f, 180f, mediaLevel(t), MEDIA)
        bars(canvas, cx, cy, r, k, t, 0f, 180f, micLevel(t), MIC)

        // núcleo
        focusOn(Focus.LIQUID)
        val glowR = r * 0.46f
        fill.shader = RadialGradient(
            cx, cy, glowR,
            intArrayOf(tint(palette.main, 70), tint(palette.main, 18), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, glowR, fill)
        fill.shader = null

        val lv = if (com.nexus.voice.local.AudioBus.level > 0.02f) {
            com.nexus.voice.local.AudioBus.level
        } else {
            0.25f + 0.2f * sin(t * 2.1).toFloat()
        }
        when (anim) {
            Anim.LIQUID -> liquid(canvas, cx, cy, r * 0.31f, k, t, lv)
            Anim.WAVE -> wave(canvas, cx, cy, r * 0.31f, k, t, lv)
            Anim.FFT -> fft(canvas, cx, cy, r, k)
            Anim.FLAT -> flat(canvas, cx, cy, r, k, t, lv)
            Anim.ORB -> orb(canvas, cx, cy, r * 0.25f, k, t, dt)
        }

        if (anim != Anim.FLAT && anim != Anim.ORB) {
            val pulse = 0.06f + 0.02f * sin(t * if (active) 6.0 else 2.0).toFloat()
            fill.color = tint(palette.alt, 235)
            canvas.drawCircle(cx, cy, r * pulse, fill)
            fill.color = tint(palette.main, 90)
            canvas.drawCircle(cx, cy, r * (pulse + 0.03f), fill)
        }

        // etiquetas de cada sección
        // separadores entre secciones
        focusOn(Focus.ALL)
        stroke.color = tint(palette.dim, 200)
        stroke.strokeWidth = 1.5f * k
        for (ang in listOf(-146f, -66f, -30f, 26f, 130f, 192f)) {
            val rad = Math.toRadians((ang + spin).toDouble())
            canvas.drawLine(
                cx + cos(rad).toFloat() * r * 0.90f, cy + sin(rad).toFloat() * r * 0.90f,
                cx + cos(rad).toFloat() * r * 0.99f, cy + sin(rad).toFloat() * r * 0.99f, stroke,
            )
        }

        // 30 fps: postInvalidateDelayed programa el siguiente frame, invalidate() solo no.
        if (animate) postInvalidateDelayed(33)
    }

    /** Núcleo líquido circular: se deforma con la voz del agente y con el micrófono. */
    private fun orb(canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float, t: Float, dt: Float) {
        // el giro mide internet; la vibración solo marca que el agente trabaja
        val speed = (6f + 130f * kotlin.math.log10(1f + net)).coerceAtMost(480f)
        val amp = if (com.nexus.voice.local.AgentBusy.working) 0.15f else 0.035f
        orbAngle += speed * dt
        val path = android.graphics.Path()
        val n = 120
        for (i in 0 until n) {
            val a = i * 2.0 * Math.PI / n + Math.toRadians(orbAngle.toDouble())
            val wobble = amp * sin(4 * a + t * 2.8).toFloat() +
                0.5f * amp * sin(7 * a - t * 3.7).toFloat()
            val rr = radius * (1f + wobble)
            val x = cx + cos(a).toFloat() * rr
            val y = cy + sin(a).toFloat() * rr
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fill.shader = RadialGradient(
            cx, cy, radius * 1.5f,
            intArrayOf(tint(palette.alt, 120), tint(palette.main, 45), Color.TRANSPARENT),
            floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.strokeWidth = 2.4f * k
        stroke.color = tint(palette.alt, 235)
        canvas.drawPath(path, stroke)
    }

    /** Onda horizontal espejada, con líneas finas: el clásico de las apps de voz. */
    private fun flat(canvas: Canvas, cx: Float, cy: Float, r: Float, k: Float, t: Float, lv: Float) {
        val real = com.nexus.voice.local.AudioBus.spectrum
        val spec = if (real.max() < 0.01f) {
            FloatArray(real.size) { 0.15f + 0.55f * kotlin.math.abs(sin(it * 0.55 + t * 3.2)).toFloat() }
        } else {
            real
        }
        val halfW = r * 0.62f
        val lines = 110
        val maxAmp = r * 0.42f
        stroke.strokeWidth = 1.4f * k
        var lastX = 0f
        var lastAmp = 0f
        for (i in 0..lines) {
            val u = i / lines.toFloat() * 2f - 1f          // -1..1
            val x = cx + u * halfW
            val shape = Math.pow((1.0 - kotlin.math.abs(u)).toDouble(), 0.55).toFloat()
            val pos = kotlin.math.abs(u) * (spec.size - 1)
            val b = pos.toInt().coerceIn(0, spec.size - 2)
            val bin = spec[b] + (spec[b + 1] - spec[b]) * (pos - b)
            val amp = maxAmp * (0.30f + lv) * shape * (0.20f + bin)
            stroke.color = blend(0xFF00FFF7.toInt(), 0xFFD45BFF.toInt(), (u + 1f) / 2f, 225)
            canvas.drawLine(x, cy - amp, x, cy + amp, stroke)
            if (i > 0) {
                stroke.color = blend(0xFF00FFF7.toInt(), 0xFFD45BFF.toInt(), (u + 1f) / 2f, 70)
                stroke.strokeWidth = 0.8f * k
                canvas.drawLine(lastX, cy - lastAmp, x, cy - amp, stroke)
                canvas.drawLine(lastX, cy + lastAmp, x, cy + amp, stroke)
                stroke.strokeWidth = 1.4f * k
            }
            lastX = x
            lastAmp = amp
        }
        stroke.strokeWidth = 1.2f * k
        stroke.color = tint(0xFF9BF6FF.toInt(), 140)
        canvas.drawLine(cx - halfW, cy, cx + halfW, cy, stroke)
    }

    private fun blend(a: Int, b: Int, f: Float, alpha: Int): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt()
        return Color.argb(alpha, r.coerceIn(0, 255), g.coerceIn(0, 255), bl.coerceIn(0, 255))
    }

    /** Aguja: barrita radial que apunta a la hora. 0° = 12 en punto, sentido horario. */
    private fun clockHand(canvas: Canvas, cx: Float, cy: Float, r: Float, k: Float, degrees: Float, inner: Float, width: Float, color: Int) {
        val a = Math.toRadians((degrees - 90f).toDouble())
        stroke.strokeWidth = width * k
        stroke.color = tint(color, 240)
        canvas.drawLine(
            cx + cos(a).toFloat() * r * inner, cy + sin(a).toFloat() * r * inner,
            cx + cos(a).toFloat() * r * 0.845f, cy + sin(a).toFloat() * r * 0.845f,
            stroke,
        )
    }

    /** Gota orgánica: radio deformado por senos, movida por el nivel de audio. */
    private fun liquid(canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float, t: Float, lv: Float) {
        val path = android.graphics.Path()
        val n = 96
        for (i in 0 until n) {
            val a = i * 2.0 * Math.PI / n
            val rr = radius * (1f + 0.16f * lv * sin(3 * a + t * 2.4).toFloat() + 0.09f * sin(5 * a - t * 3.1).toFloat())
            val x = cx + cos(a).toFloat() * rr
            val y = cy + sin(a).toFloat() * rr
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fill.shader = null
        fill.color = tint(palette.main, 40)
        canvas.drawPath(path, fill)
        stroke.strokeWidth = 2.5f * k
        stroke.color = tint(palette.alt, 220)
        canvas.drawPath(path, stroke)
    }

    /** Onda polar: sinusoide sobre el círculo, como un osciloscopio. */
    private fun wave(canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float, t: Float, lv: Float) {
        val path = android.graphics.Path()
        val n = 160
        val amp = radius * (0.05f + 0.35f * lv)
        for (i in 0 until n) {
            val a = i * 2.0 * Math.PI / n
            val rr = radius + amp * sin(9 * a + t * 6.0).toFloat()
            val x = cx + cos(a).toFloat() * rr
            val y = cy + sin(a).toFloat() * rr
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        stroke.strokeWidth = 2.5f * k
        stroke.color = tint(palette.main, 230)
        canvas.drawPath(path, stroke)
    }

    /** Espectro real del micrófono: 32 barras radiales. */
    private fun fft(canvas: Canvas, cx: Float, cy: Float, r: Float, k: Float) {
        val real = com.nexus.voice.local.AudioBus.spectrum
        val t = (System.currentTimeMillis() - t0) / 1000f
        // sin micrófono activo mostramos un espectro de prueba para ver el efecto
        val spec = if (real.max() < 0.01f) {
            FloatArray(real.size) { 0.12f + 0.5f * kotlin.math.abs(sin(it * 0.7 + t * 4.0)).toFloat() }
        } else {
            real
        }
        stroke.strokeWidth = 2.2f * k
        stroke.color = tint(palette.alt, 220)
        val base = r * 0.20f
        for (i in spec.indices) {
            val a = Math.toRadians(-90.0 + i * 360.0 / spec.size)
            val h = r * (0.02f + spec[i] * 0.17f)
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            canvas.drawLine(cx + c * base, cy + s * base, cx + c * (base + h), cy + s * (base + h), stroke)
        }
    }

    /** Un recurso por anillo: pista tenue completa + tramo brillante proporcional al valor. */
    private fun resourceRing(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, k: Float,
        value: Int, color: Int, rotation: Float,
    ) {
        if (value < 0) return
        // pista fija cian, más fina que el tramo de valor
        stroke.strokeWidth = 1.2f * k
        stroke.color = tint(0xFF00FFF7.toInt(), 80)
        canvas.drawCircle(cx, cy, radius, stroke)
        stroke.strokeWidth = 2.5f * k
        stroke.color = tint(color, 230)
        canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius, -90f + rotation, 360f * value / 100f, false, stroke)
    }

    private fun bars(canvas: Canvas, cx: Float, cy: Float, r: Float, k: Float, t: Float, from: Float, span: Float, level: Float, color: Int) {
        stroke.color = tint(color, 215)
        stroke.strokeWidth = 3f * k
        val n = 30
        for (i in 0 until n) {
            val a = Math.toRadians((from + i * span / n).toDouble())
            val wave = (sin(t * 7.0 + i * 1.3) * 0.5 + 0.5).toFloat()
            val h = min((0.02f + level * wave * 0.16f) * r, 0.18f * r)  // no pasan del reloj
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            canvas.drawLine(
                cx + c * r * 0.62f, cy + s * r * 0.62f,
                cx + c * (r * 0.62f + h), cy + s * (r * 0.62f + h),
                stroke,
            )
        }
    }

    private enum class Style { SOLID, DASH, DOTS, SQUARE }

    private fun dataArc(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, width: Float,
        start: Float, sweep: Float, frac: Float, color: Int, style: Style,
        trackAlpha: Int = 45,
    ) {
        stroke.strokeWidth = width
        stroke.color = tint(color, trackAlpha)
        if (trackAlpha > 0) stroke(canvas, cx, cy, radius, start, sweep, style)
        stroke.color = tint(color, 235)
        stroke(canvas, cx, cy, radius, start, sweep * frac.coerceIn(0f, 1f), style)
    }

    /** Igual que drawArc, pero con estilo: sólido, rayado o puntos (cada dato se distingue sin depender del color). */
    private fun stroke(canvas: Canvas, cx: Float, cy: Float, radius: Float, start: Float, sweep: Float, style: Style) {
        when (style) {
            Style.SOLID -> canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius, start, sweep, false, stroke)
            Style.DASH -> {
                var a = start
                while (a < start + sweep) {
                    canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius, a, min(3f, start + sweep - a), false, stroke)
                    a += 7f
                }
            }
            Style.DOTS -> {
                fill.color = stroke.color
                var a = start
                while (a < start + sweep) {
                    val rad = Math.toRadians(a.toDouble())
                    canvas.drawCircle(cx + cos(rad).toFloat() * radius, cy + sin(rad).toFloat() * radius, stroke.strokeWidth * 0.5f, fill)
                    a += 5f
                }
                fill.color = Color.TRANSPARENT
            }
            Style.SQUARE -> {
                fill.color = stroke.color
                // cuadrados del mismo tamaño que los círculos, orientación fija
                val half = stroke.strokeWidth * 0.5f
                var a = start
                while (a < start + sweep) {
                    val rad = Math.toRadians(a.toDouble())
                    val x = cx + cos(rad).toFloat() * radius
                    val y = cy + sin(rad).toFloat() * radius
                    canvas.drawRect(x - half, y - half, x + half, y + half, fill)
                    a += 6f
                }
                fill.color = Color.TRANSPARENT
            }
        }
    }

    /** Micrófono: se apaga mientras el agente habla, para no capturar su propia voz. */
    private fun micLevel(t: Float): Float {
        if (com.nexus.voice.local.AgentSpeech.active) return 0f
        val mic = com.nexus.voice.local.AudioBus.level
        return if (mic > 0.02f) (0.25f + mic * 4f).coerceAtMost(1f) else 0.08f
    }

    /** Reproducción: solo sabemos si suena algo y a qué volumen, no su amplitud real. */
    private fun mediaLevel(t: Float): Float = if (media > 0.01f) media * (0.75f + 0.25f * sin(t * 5.0).toFloat()) else 0.03f

    private fun batteryColor(): Int = when {
        battery in 0..15 -> 0xFFE5484D.toInt()
        battery in 16..35 -> 0xFFF5A524.toInt()
        else -> 0xFF30A46C.toInt()
    }

    private fun notifColor(): Int = NOTIF

    private fun focusOn(layer: Focus) {
        fade = if (!dimOthers || focus == Focus.ALL || focus == layer) 1f else 0.25f
    }

    private fun tint(color: Int, a: Int): Int {
        val alpha = (a * fade).toInt().coerceIn(0, 255)
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }
}
