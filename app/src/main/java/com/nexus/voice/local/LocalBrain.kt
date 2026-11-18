package com.nexus.voice.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Router local. En el teléfono (arm64) usa Needle 2, un modelo de 45M de sólo
 * tool calling incrustado en la librería: si no está seguro devuelve una lista
 * vacía y la petición se escala a la nube. En el emulador (x86_64) sigue usando
 * FunctionGemma 270M vía llama.cpp.
 */
class LocalBrain(private val context: Context) {

    /** [tool] es null cuando no sabe qué hacer: escalar. */
    data class Decision(val tool: String?, val args: String) {
        val escalate: Boolean get() = tool == null || tool == CLOUD
    }

    private val file = File(context.filesDir, MODEL_FILE)
    private val handle = AtomicReference(0L)
    private val worker = Executors.newSingleThreadExecutor()
    private val grammar: String by lazy { context.assets.open(GRAMMAR_FILE).bufferedReader().use { it.readText() } }
    private val useNeedle = Needle.available

    var status: (String) -> Unit = {}

    val installed: Boolean get() = useNeedle || file.exists()
    val ready: Boolean get() = useNeedle || handle.get() != 0L

    fun load() {
        if (!installed) {
            status("sin modelo local (apps y linterna funcionan igual)")
            return
        }
        worker.execute {
            val started = System.currentTimeMillis()
            if (useNeedle) {
                val rc = try {
                    Needle.nativeInit(TOOLS)
                } catch (t: Throwable) {
                    status("needle falló: ${t.message}")
                    -1
                }
                if (rc >= 0) {
                    status("router needle listo en ${System.currentTimeMillis() - started} ms")
                    // primera llamada de calentamiento: sin esto cuesta ~1 s
                    route("enciende la linterna") { }
                }
                return@execute
            }
            val h = try {
                Llama.nativeLoad(file.absolutePath, THREADS)
            } catch (t: Throwable) {
                status("modelo local falló: ${t.message}")
                0L
            }
            if (h != 0L) {
                handle.set(h)
                status("modelo local listo en ${System.currentTimeMillis() - started} ms")
                route("enciende la linterna") { }
            }
        }
    }

    fun route(text: String, onDecision: (Decision) -> Unit) {
        if (!ready) {
            onDecision(Decision(null, ""))
            return
        }
        worker.execute {
            val started = System.currentTimeMillis()
            val decision = try {
                parse(if (useNeedle) Needle.nativeComplete(text, MAX_TOKENS) else Llama.nativeGenerate(handle.get(), prompt(text), grammar, MAX_TOKENS))
            } catch (t: Throwable) {
                status("router falló: ${t.message}")
                Decision(null, "")
            }
            onDecision(decision)
            status("router: ${decision.tool ?: "escalar"} en ${System.currentTimeMillis() - started} ms")
        }
    }

    fun close() {
        if (useNeedle) {
            Needle.nativeReset()
            worker.shutdown()
            return
        }
        val h = handle.getAndSet(0L)
        if (h != 0L) Llama.nativeFree(h)
        worker.shutdown()
    }

    /** Acepta la respuesta de Needle (`function_calls`) y la de llama.cpp (`tool`). */
    private fun parse(raw: String): Decision = try {
        val json = JSONObject(raw.trim())
        val calls = json.optJSONArray("function_calls")
        when {
            calls != null && calls.length() > 0 -> {
                val call = calls.getJSONObject(0)
                Decision(call.optString("name").ifBlank { null }, call.optJSONObject("arguments")?.toString() ?: "{}")
            }
            calls != null -> Decision(null, "")
            else -> Decision(json.optString("tool").ifBlank { null }, json.optJSONObject("args")?.toString() ?: "{}")
        }
    } catch (e: Exception) {
        Decision(null, "")
    }

    private fun prompt(text: String) =
        "<bos><start_of_turn>developer\n$SYSTEM<end_of_turn>\n" +
            "<start_of_turn>user\n$text<end_of_turn>\n<start_of_turn>model\n"

    companion object {
        const val MODEL_FILE = "router.gguf"
        const val GRAMMAR_FILE = "router.gbnf"
        const val CLOUD = "cloud"
        private const val THREADS = 4
        private const val MAX_TOKENS = 128

        // Las tres acciones locales. Escalar a la nube = lista de llamadas vacía.
        private val TOOLS = JSONArray()
            .put(
                JSONObject()
                    .put("name", "open_app")
                    .put("description", "Open an installed Android app by name.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject().put("name", JSONObject().put("type", "string")))
                        .put("required", JSONArray().put("name"))),
            )
            .put(
                JSONObject()
                    .put("name", "flashlight")
                    .put("description", "Turn the phone flashlight on or off.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject().put("on", JSONObject().put("type", "boolean")))
                        .put("required", JSONArray().put("on"))),
            )
            .put(
                JSONObject()
                    .put("name", "set_rotation")
                    .put("description", "Turn automatic screen rotation on or off.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject().put("on", JSONObject().put("type", "boolean")))
                        .put("required", JSONArray().put("on"))),
            )
            .put(
                JSONObject()
                    .put("name", "set_brightness")
                    .put("description", "Set screen brightness to a percentage between 0 and 100.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject().put("percent", JSONObject().put("type", "integer")))
                        .put("required", JSONArray().put("percent"))),
            )
            .put(
                JSONObject()
                    .put("name", "auto_brightness")
                    .put("description", "Turn automatic brightness on or off.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject().put("on", JSONObject().put("type", "boolean")))
                        .put("required", JSONArray().put("on"))),
            )
            .put(
                JSONObject()
                    .put("name", "ask_cloud")
                    .put("description", "Ask the cloud assistant. Use it for knowledge, internet, weather, news, or anything not in this list.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject().put("query", JSONObject().put("type", "string")))
                        .put("required", JSONArray().put("query"))),
            )
            .put(
                JSONObject()
                    .put("name", "send_message")
                    .put("description", "Send an SMS message to a contact by name.")
                    .put("parameters", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject()
                            .put("contact", JSONObject().put("type", "string"))
                            .put("text", JSONObject().put("type", "string")))
                        .put("required", JSONArray().put("contact").put("text"))),
            )
            .put(
                JSONObject()
                    .put("name", "screenshot")
                    .put("description", "Take a screenshot of the phone screen.")
                    .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject())),
            )
            .put(
                JSONObject()
                    .put("name", "take_photo")
                    .put("description", "Take a photo with the camera.")
                    .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject())),
            )
            .toString()

        private const val SYSTEM =
            "Eres el router de un launcher de Android. Responde con un solo objeto JSON " +
                "compacto y nada más. Herramientas: open_app (abre una app instalada), " +
                "flashlight (enciende o apaga la linterna), set_rotation (activa o desactiva la rotación automática), " +
                "set_brightness (fija el brillo en un porcentaje), auto_brightness (brillo automático), take_photo (toma una foto), " +
                "send_message (manda un mensaje de texto a un contacto), ask_cloud (todo lo demás: " +
                "conocimiento, internet, clima, noticias, preguntas)." +
                " / You are an Android launcher router. Reply with one compact JSON object only."
    }
}
