package com.nexus.voice.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalParserTest {

    @Test
    fun opensAppFromCommonPhrasings() {
        assertEquals(LocalCommand.OpenApp("whatsapp"), LocalParser.parse("Abre WhatsApp"))
        assertEquals(LocalCommand.OpenApp("chrome"), LocalParser.parse("ábreme la app de Chrome"))
        assertEquals(LocalCommand.OpenApp("camara"), LocalParser.parse("abre la aplicación de cámara"))
        assertEquals(LocalCommand.OpenApp("ajustes"), LocalParser.parse("lanza ajustes"))
    }

    @Test
    fun togglesTorch() {
        assertEquals(LocalCommand.Torch(true), LocalParser.parse("prende la linterna"))
        assertEquals(LocalCommand.Torch(true), LocalParser.parse("enciende el flash"))
        assertEquals(LocalCommand.Torch(false), LocalParser.parse("apaga la linterna"))
        assertEquals(LocalCommand.Torch(true), LocalParser.parse("pon la linterna"))
        assertEquals(LocalCommand.Torch(false), LocalParser.parse("quita el flash"))
    }

    @Test
    fun leavesEverythingElseToTheModel() {
        assertNull(LocalParser.parse("envía un mensaje a Amelia diciendo que ya voy"))
        assertNull(LocalParser.parse("¿qué tiempo hace?"))
        assertNull(LocalParser.parse("abre"))
        assertNull(LocalParser.parse(""))
    }
}
