package com.nexus.voice.local

/** Comandos que el dispositivo puede ejecutar sin modelo y sin red. */
object LocalParser {

    private val PHOTO = listOf(
        "toma una foto", "tomate una foto", "saca una foto", "haz una foto", "toma foto",
        "tomar una foto", "toma una selfie", "saca una selfie", "take a photo",
        "take a picture", "take a selfie", "snap a photo",
    )

    private val OPEN = Regex(
        "^(?:abre|abreme|abrir|abrime|lanza|lanzar|inicia|iniciar|ejecuta|ejecutar|entra a|entrar a)" +
            "\\s+(?:la\\s+|el\\s+)?(?:app\\s+(?:de\\s+)?|aplicacion\\s+(?:de\\s+)?)?(.+)$",
    )
    private val NOTIFICATIONS = listOf(
        "notificaciones", "notificacion", "avisos", "avisos nuevos", "novedades",
        "notifications", "whats new",
    )

    private val SCREENSHOT = listOf(
        "captura de pantalla", "captura", "screenshot", "pantallazo", "screen shot",
    )

    private val TIME = listOf(
        "que hora es", "que horas son", "dime la hora", "hora es", "what time",
    )
    private val DATE = listOf(
        "que dia es", "que dia estamos", "fecha de hoy", "que fecha", "what day", "what date",
    )

    private val STATUS = listOf(
        "bateria", "battery", "cuanta carga", "nivel de carga", "wifi", "senal",
        "estado del telefono", "estado del dispositivo", "como esta el telefono",
    )

    private val VERBS = listOf(
        "prende", "prender", "enciende", "encender", "activa", "activar", "pon", "poner",
        "apaga", "apagar", "desactiva", "desactivar", "quita", "quitar",
    )

    /** "manda un mensaje a mamá que llego tarde" / "text mom saying i'm late". */
    private val MESSAGE = Regex(
        "^(?:manda|mandale|envia|enviale|escribe|escribele|text)\\s+" +
            "(?:un\\s+|le\\s+)?(?:mensaje\\s+|message\\s+)?(?:a\\s+)?" +
            "(.+?)\\s+(?:que|diciendo|saying|texto)\\s+(.+)$",
    )

    fun parse(raw: String): ToolCall? {
        val t = normalize(raw)
        if (t.isEmpty()) return null

        if (VERBS.any { t.contains(it) } && (t.contains("linterna") || t.contains("flash"))) {
            val off = listOf("apaga", "desactiva", "quita").any { t.contains(it) }
            return ToolCall("flashlight", """{"on":${!off}}""")
        }

        if (t.contains("brillo") || t.contains("brightness")) {
            if (t.contains("automatic") || t.contains("auto")) {
                val off = listOf("quita", "desactiva", "apaga", "off").any { t.contains(it) }
                return ToolCall("auto_brightness", """{"on":${!off}}""")
            }
            Regex("(\\d{1,3})").find(t)?.groupValues?.get(1)?.toIntOrNull()?.let {
                return ToolCall("set_brightness", """{"percent":${it.coerceIn(0, 100)}}""")
            }
            if (listOf("sube", "subir", "aumenta", "mas").any { t.contains(it) }) {
                return ToolCall("brightness_by", """{"delta":20}""")
            }
            if (listOf("baja", "bajar", "reduce", "menos").any { t.contains(it) }) {
                return ToolCall("brightness_by", """{"delta":-20}""")
            }
        }

        if ((t.contains("rotacion") || t.contains("rotation")) &&
            (VERBS.any { t.contains(it) } || t.contains("bloquea") || t.contains("desbloquea") || t.contains("fija"))
        ) {
            val off = !t.contains("desbloquea") &&
                listOf("apaga", "desactiva", "quita", "bloquea", "fija", "off").any { t.contains(it) }
            return ToolCall("set_rotation", """{"on":${!off}}""")
        }

        MESSAGE.matchEntire(t)?.let { match ->
            val contact = match.groupValues[1].trim()
            val body = match.groupValues[2].trim()
            if (contact.isNotEmpty() && body.isNotEmpty()) {
                val json = "{\"contact\":\"" + contact.replace("\"", "") +
                    "\",\"text\":\"" + body.replace("\"", "") + "\"}"
                return ToolCall("send_message", json)
            }
        }

        if (TIME.any { t.contains(it) }) return ToolCall("time")
        if (DATE.any { t.contains(it) }) return ToolCall("date")
        if (NOTIFICATIONS.any { t.contains(it) }) return ToolCall("notifications")
        if (STATUS.any { t.contains(it) }) return ToolCall("status")

        OPEN.matchEntire(t)?.let { match ->
            val target = match.groupValues[1].trim().removePrefix("de ").trim()
            if (target.isNotEmpty()) return ToolCall("open_app", """{"name":"$target"}""")
        }

        if (SCREENSHOT.any { t.contains(it) }) return ToolCall("screenshot")
        if (PHOTO.any { t.contains(it) }) return ToolCall("take_photo")
        return null
    }

    /** Lowercase, accents stripped, single spaces. "Ábreme el WhatsApp" -> "abreme el whatsapp". */
    fun normalize(text: String): String = java.text.Normalizer
        .normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
}
