package com.nexus.voice.local

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * Local FunctionGemma 270M router (GGUF via llama.cpp) with grammar-constrained output:
 * the model can only emit one of the four tool JSON objects, so parsing never guesses.
 */
class LocalBrain(private val context: Context) {

    /** [tool] is null when the model does not know what to do: escalate. */
    data class Decision(val tool: String?, val args: String) {
        val escalate: Boolean get() = tool == null || tool == CLOUD
    }

    private val file = File(context.filesDir, MODEL_FILE)
    private val handle = AtomicReference(0L)
    private val worker = Executors.newSingleThreadExecutor()
    private val grammar: String by lazy { context.assets.open(GRAMMAR_FILE).bufferedReader().use { it.readText() } }

    var status: (String) -> Unit = {}

    val installed: Boolean get() = file.exists()
    val ready: Boolean get() = handle.get() != 0L

    /** Loads in the background; llama.cpp takes well under a second. */
    fun load() {
        if (!installed) {
            status("sin modelo local (apps y linterna funcionan igual)")
            return
        }
        worker.execute {
            val started = System.currentTimeMillis()
            val h = try {
                Llama.nativeLoad(file.absolutePath, THREADS)
            } catch (t: Throwable) {
                status("modelo local falló: ${t.message}")
                0L
            }
            if (h != 0L) {
                handle.set(h)
                status("modelo local listo en ${System.currentTimeMillis() - started} ms")
            }
        }
    }

    fun route(text: String, onDecision: (Decision) -> Unit) {
        val h = handle.get()
        if (h == 0L) {
            onDecision(Decision(null, ""))
            return
        }
        worker.execute {
            val started = System.currentTimeMillis()
            val decision = try {
                parse(Llama.nativeGenerate(h, prompt(text), grammar, MAX_TOKENS))
            } catch (t: Throwable) {
                status("router falló: ${t.message}")
                Decision(null, "")
            }
            onDecision(decision)
            status("router: ${decision.tool ?: "sin tool"} en ${System.currentTimeMillis() - started} ms")
        }
    }

    fun close() {
        val h = handle.getAndSet(0L)
        if (h != 0L) Llama.nativeFree(h)
        worker.shutdown()
    }

    private fun parse(raw: String): Decision = try {
        val json = JSONObject(raw.trim())
        val tool = json.optString("tool").ifBlank { null }
        Decision(tool, json.optJSONObject("args")?.toString() ?: "{}")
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
        private const val MAX_TOKENS = 64

        // Same text as training/eval.py: ES + EN, so a Spanish command and an English one
        // land on the same tools.
        private const val SYSTEM =
            "Eres el router de un launcher de Android. Responde con un solo objeto JSON " +
                "compacto y nada más. Herramientas: open_app (abre una app instalada), " +
                "flashlight (enciende o apaga la linterna), take_photo (toma una foto), " +
                "cloud (todo lo demás: mensajes, llamadas, preguntas, internet, ajustes)." +
                " / You are an Android launcher router. Reply with one compact JSON object only."
    }
}
