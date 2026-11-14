package com.nexus.voice

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("ivy", Context.MODE_PRIVATE)
    fun onboarded(c: Context) = sp(c).getBoolean("onboarded", false)
    fun setOnboarded(c: Context) = sp(c).edit().putBoolean("onboarded", true).apply()

    /** Intención del usuario: la escucha de la palabra de activación debe estar activa. */
    fun listening(c: Context) = sp(c).getBoolean("listening", true)
    fun setListening(c: Context, on: Boolean) = sp(c).edit().putBoolean("listening", on).apply()
}
