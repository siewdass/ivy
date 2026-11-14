package com.nexus.voice.local

import org.json.JSONObject

/** Una herramienta a ejecutar: el nombre y sus argumentos en JSON. */
data class ToolCall(val name: String, val args: String = "{}") {
    fun arg(key: String): String? = try {
        JSONObject(args).optString(key).ifBlank { null }
    } catch (e: Exception) {
        null
    }

    fun boolArg(key: String, fallback: Boolean): Boolean = arg(key)?.toBooleanStrictOrNull() ?: fallback
    fun intArg(key: String): Int? = arg(key)?.toIntOrNull()
}
