package com.nexus.voice

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("ivy", Context.MODE_PRIVATE)
    fun onboarded(c: Context) = sp(c).getBoolean("onboarded", false)
    fun setOnboarded(c: Context) = sp(c).edit().putBoolean("onboarded", true).apply()

    /** Intención del usuario: la escucha de la palabra de activación debe estar activa. */
    fun listening(c: Context) = sp(c).getBoolean("listening", true)
    fun setListening(c: Context, on: Boolean) = sp(c).edit().putBoolean("listening", on).apply()

    /** Voz de mujer (por defecto) o de hombre; cada una es su propio paquete. */
    fun voiceMujer(c: Context) = sp(c).getBoolean("voice_mujer", true)
    fun setVoiceMujer(c: Context, on: Boolean) = sp(c).edit().putBoolean("voice_mujer", on).apply()

    /** Oído: moonshine tiny (32 MB) por defecto; kroko (114 MB) si se elige. */
    fun earMoonshine(c: Context) = sp(c).getBoolean("ear_moon", true)
    fun setEarMoonshine(c: Context, on: Boolean) = sp(c).edit().putBoolean("ear_moon", on).apply()

    /** Una sola vez por versión: mide la voz propia en este teléfono. */
    fun benchDone(c: Context) = sp(c).getBoolean("bench_tts", false)
    fun setBenchDone(c: Context) = sp(c).edit().putBoolean("bench_tts", true).apply()
}
