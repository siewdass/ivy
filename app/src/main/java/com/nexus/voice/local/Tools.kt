package com.nexus.voice.local

import android.content.Context
import android.os.PowerManager
import android.provider.ContactsContract

/**
 * Un solo ejecutor para todas las herramientas. Da igual si la eligió Needle,
 * el parser offline o (más adelante) el agente de nube: siempre responde con el
 * mensaje que Ivy dice en voz alta.
 */
class Tools(private val context: Context) {

    private val actions = LocalActions(context)

    /** Sin pantalla no hay dónde mostrarlo: se avisa en vez de fallar. */
    private val NEEDS_SCREEN = setOf(
        "open_app", "take_photo", "screenshot",
        "set_rotation", "set_brightness", "brightness_by", "auto_brightness",
    )

    fun run(call: ToolCall, speak: (String) -> Unit, done: () -> Unit) {
        // con la pantalla apagada Ivy sigue oyendo, pero nada de lo que exige ver
        if (call.name in NEEDS_SCREEN && screenOff()) {
            speak("eso necesita la pantalla encendida")
            done()
            return
        }
        when (call.name) {
            "open_app" -> answer(speak, done) {
                call.arg("name")?.let { actions.openApp(it) } ?: "¿qué app abro?"
            }

            "flashlight" -> answer(speak, done) { actions.torch(call.boolArg("on", true)) }

            "take_photo" -> answer(speak, done) { actions.photo() }

            "screenshot" -> {
                if (!com.nexus.voice.capture.ScreenshotService.available) {
                    speak("activa capturas de pantalla en ajustes, en accesibilidad")
                    done()
                } else {
                    com.nexus.voice.capture.ScreenshotService.capture { ok ->
                        speak(if (ok) "captura guardada en la galería" else "no pude tomar la captura")
                        done()
                    }
                }
            }

            "set_rotation" -> answer(speak, done) { actions.rotation(call.boolArg("on", true)) }

            "set_brightness" -> answer(speak, done) {
                call.intArg("percent")?.let { actions.brightness(it) } ?: "¿qué brillo pongo?"
            }

            "brightness_by" -> answer(speak, done) { actions.brightnessBy(call.intArg("delta") ?: 20) }

            "auto_brightness" -> answer(speak, done) { actions.autoBrightness(call.boolArg("on", true)) }

            "notifications" -> answer(speak, done) { com.nexus.voice.notify.NotifyStore.summary() }

            "status" -> answer(speak, done) { DeviceStatus.spoken(context) }

            "time" -> answer(speak, done) { DeviceStatus.clock() }

            "date" -> answer(speak, done) { DeviceStatus.date() }

            "send_message" -> sendMessage(call, speak, done)

            else -> {
                speak("no sé cómo hacer eso")
                done()
            }
        }
    }

    private fun screenOff(): Boolean =
        !(context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive

    private inline fun answer(speak: (String) -> Unit, done: () -> Unit, message: () -> String) {
        speak(message())
        done()
    }

    /**
     * Enviar un mensaje es irreversible: se resuelve el contacto, se pide
     * confirmación y recién después se manda.
     */
    private fun sendMessage(call: ToolCall, speak: (String) -> Unit, done: () -> Unit) {
        val contact = call.arg("contact")
        val text = call.arg("text")
        if (contact == null || text == null) {
            speak("dime a quién y qué mensaje")
            done()
            return
        }
        if (!PermissionAsk.has(context, android.Manifest.permission.READ_CONTACTS)) {
            speak(PermissionAsk.askPermission(context, android.Manifest.permission.READ_CONTACTS, "contactos"))
            done()
            return
        }
        // 1. Si hay una notificación con acción de responder, se contesta por ahí:
        //    no necesita permiso de SMS y no abre la app de mensajes.
        val reply = com.nexus.voice.notify.NotifyStore.findReply(contact)
        if (reply != null) {
            speak("te pregunté si respondo por ${reply.app} a $contact")
            done()
            PermissionAsk.confirm(context, "Responder por ${reply.app}", "\"$text\"") {
                if (sendReply(reply, text)) speak("mensaje enviado a $contact")
                else speak("no pude responder, abre la app de mensajes")
            }
            return
        }

        // 2. Sin notificación viva: se abre el compositor con el texto listo.
        val number = findNumber(contact)
        if (number == null) {
            speak("no encuentro a $contact en contactos")
            done()
            return
        }
        speak("te dejé el mensaje listo para $contact")
        done()
        PermissionAsk.confirm(context, "Abrir mensaje a $contact", "$number\n\n\"$text\"") {
            val intent = android.content.Intent(
                android.content.Intent.ACTION_SENDTO,
                android.net.Uri.parse("smsto:$number"),
            ).apply {
                putExtra("sms_body", text)
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (e: Exception) {
                speak("no hay app de mensajes")
            }
        }
    }

    /** Rellena la acción de respuesta de la notificación y la dispara. */
    private fun sendReply(reply: com.nexus.voice.notify.NotifyStore.Reply, text: String): Boolean = try {
        val intent = android.content.Intent()
        val results = android.os.Bundle()
        reply.inputs.forEach { input ->
            if (input.allowFreeFormInput) results.putCharSequence(input.resultKey, text)
        }
        android.app.RemoteInput.addResultsToIntent(reply.inputs.toTypedArray(), intent, results)
        reply.intent.send(context, 0, intent)
        true
    } catch (e: Exception) {
        false
    }

    /** Busca por nombre de contacto; devuelve el primer número. */
    private fun findNumber(name: String): String? {
        val wanted = LocalParser.normalize(name)
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val display = LocalParser.normalize(cursor.getString(0).orEmpty())
                val number = cursor.getString(1).orEmpty()
                if (display == wanted || display.startsWith(wanted) || display.contains(wanted)) {
                    return number.replace(" ", "")
                }
            }
        }
        return null
    }
}
