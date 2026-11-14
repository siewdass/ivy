package com.nexus.voice.local

/** Puente JNI sobre el motor C de Needle 2. El modelo va incrustado en la librería. */
internal object Needle {
    val available: Boolean = try {
        System.loadLibrary("nexus_needle")
        true
    } catch (t: Throwable) {
        false
    }

    external fun nativeInit(tools: String): Int
    external fun nativeComplete(input: String, maxTokens: Int): String
    external fun nativeReset()
}
