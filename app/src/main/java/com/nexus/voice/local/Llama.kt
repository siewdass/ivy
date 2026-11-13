package com.nexus.voice.local

/** Thin JNI layer over llama.cpp. One handle = one loaded model, reused per command. */
internal object Llama {
    init {
        System.loadLibrary("nexus_llama")
    }

    external fun nativeLoad(path: String, threads: Int): Long
    external fun nativeGenerate(handle: Long, prompt: String, grammar: String, nPredict: Int): String
    external fun nativeFree(handle: Long)
}
