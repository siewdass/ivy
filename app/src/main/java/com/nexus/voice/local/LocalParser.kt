package com.nexus.voice.local

/** Commands the device can run with no model and no network. */
sealed interface LocalCommand {
    data class OpenApp(val query: String) : LocalCommand
    data class Torch(val on: Boolean) : LocalCommand
    data object Photo : LocalCommand
    data object Notifications : LocalCommand
    data object Status : LocalCommand
    data class Rotation(val on: Boolean) : LocalCommand
}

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

    private val STATUS = listOf(
        "bateria", "battery", "cuanta carga", "nivel de carga", "wifi", "senal",
        "estado del telefono", "estado del dispositivo", "como esta el telefono",
    )

    private val TORCH_VERBS = listOf(
        "prende", "prender", "enciende", "encender", "activa", "activar", "pon", "poner",
        "apaga", "apagar", "desactiva", "desactivar", "quita", "quitar",
    )

    fun parse(raw: String): LocalCommand? {
        val t = normalize(raw)
        if (t.isEmpty()) return null

        if (TORCH_VERBS.any { t.contains(it) } && (t.contains("linterna") || t.contains("flash"))) {
            val off = listOf("apaga", "desactiva", "quita").any { t.contains(it) }
            return LocalCommand.Torch(!off)
        }

        if ((t.contains("rotacion") || t.contains("rotation")) &&
            (TORCH_VERBS.any { t.contains(it) } || t.contains("bloquea") || t.contains("desbloquea") || t.contains("fija"))
        ) {
            val off = !t.contains("desbloquea") && listOf("apaga", "desactiva", "quita", "bloquea", "fija", "off").any { t.contains(it) }
            return LocalCommand.Rotation(!off)
        }

        if (NOTIFICATIONS.any { t.contains(it) }) return LocalCommand.Notifications
        if (STATUS.any { t.contains(it) }) return LocalCommand.Status

        OPEN.matchEntire(t)?.let { match ->
            val target = match.groupValues[1].trim().removePrefix("de ").trim()
            if (target.isNotEmpty()) return LocalCommand.OpenApp(target)
        }

        if (PHOTO.any { t.contains(it) }) return LocalCommand.Photo
        return null
    }

    /** Lowercase, accents stripped, single spaces. "Ábreme el WhatsApp" -> "abreme el whatsapp". */
    fun normalize(text: String): String = java.text.Normalizer
        .normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
}
