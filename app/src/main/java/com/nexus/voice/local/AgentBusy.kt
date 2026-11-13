package com.nexus.voice.local

/** true mientras el agente escucha, piensa o responde. */
object AgentBusy {
    @Volatile var working = false
}
