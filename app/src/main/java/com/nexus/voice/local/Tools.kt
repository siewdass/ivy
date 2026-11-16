package com.nexus.voice.local

import android.content.Context
import android.provider.ContactsContract
import android.telephony.SmsManager

/**
 * Un solo ejecutor para todas las herramientas. Da igual si la eligió Needle,
 * el parser offline o (más adelante) el agente de nube: siempre responde con el
 * mensaje que Ivy dice en voz alta.
 */
class Tools(private val context: Context) {

    private val actions = LocalActions(context)

    fun run(call: ToolCall, speak: (String) -> Unit, done: () -> Unit) {
        when (call.name) {
            "open_app" -> answer(speak, done) {
                call.arg("name")?.let { actions.openApp(it) } ?: "¿qué app abro?"
            }

            "flashlight" -> answer(speak, done) { actions.torch(call.boolArg("on", true)) }

            "take_photo" -> answer(speak, done) { actions.photo() }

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
        val number = findNumber(contact)
        if (number == null) {
            speak("no encuentro a $contact en contactos")
            done()
            return
        }
        speak("te pregunté si envío el mensaje a $contact")
        done()
        PermissionAsk.confirm(context, "Enviar a $contact", "$number\n\n\"$text\"") {
            if (!PermissionAsk.has(context, android.Manifest.permission.SEND_SMS)) {
                PermissionAsk.askPermission(context, android.Manifest.permission.SEND_SMS, "mensajes")
                return@confirm
            }
            try {
                val sms = context.getSystemService(SmsManager::class.java)
                sms.sendTextMessage(number, null, text, null, null)
                speak("mensaje enviado a $contact")
            } catch (e: Exception) {
                speak("no pude enviar el mensaje")
            }
        }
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
