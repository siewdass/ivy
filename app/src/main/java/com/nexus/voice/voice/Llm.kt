package com.nexus.voice.voice

import com.nexus.voice.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** DeepSeek chat completions (API compatible con OpenAI), streaming SSE. Sin bucle de agente todavía. */
object Llm {

    private const val URL_CHAT = "https://api.deepseek.com/chat/completions"
    const val MODEL = "deepseek-chat"
    private const val SYSTEM =
        "Eres Nexus, un asistente de voz dentro del teléfono. Respondes en español, " +
            "breve: una o dos frases, sin listas ni formato. Si no sabes algo, lo dices."

    val hasKey: Boolean get() = BuildConfig.LLM_KEY.isNotBlank()

    fun ask(
        userText: String,
        onDelta: (String) -> Unit,
        onDone: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val key = BuildConfig.LLM_KEY
        if (key.isBlank()) {
            onError("falta DEEPSEEK_KEY en local.properties")
            return
        }
        Thread {
            try {
                val conn = URL(URL_CHAT).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 15_000
                conn.readTimeout = 60_000
                conn.setRequestProperty("Authorization", "Bearer $key")
                conn.setRequestProperty("Content-Type", "application/json")

                val body = JSONObject()
                    .put("model", MODEL)
                    .put("stream", true)
                    .put(
                        "messages",
                        JSONArray()
                            .put(JSONObject().put("role", "system").put("content", SYSTEM))
                            .put(JSONObject().put("role", "user").put("content", userText)),
                    )

                conn.outputStream.use { it.write(body.toString().toByteArray()) }

                val code = conn.responseCode
                if (code !in 200..299) {
                    val detail = conn.errorStream?.bufferedReader()?.readText().orEmpty().take(200)
                    onError("HTTP $code $detail")
                    return@Thread
                }

                conn.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!line.startsWith("data: ")) continue
                        val payload = line.removePrefix("data: ")
                        if (payload == "[DONE]") break
                        val delta = JSONObject(payload)
                            .optJSONArray("choices")
                            ?.optJSONObject(0)
                            ?.optJSONObject("delta")
                            ?.optString("content")
                            .orEmpty()
                        if (delta.isNotEmpty()) onDelta(delta)
                    }
                }
                onDone()
            } catch (e: Exception) {
                onError(e.message ?: "error de red")
            }
        }.start()
    }
}
