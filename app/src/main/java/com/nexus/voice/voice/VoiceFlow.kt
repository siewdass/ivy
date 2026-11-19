package com.nexus.voice.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.nexus.voice.local.LocalActions
import com.nexus.voice.local.LocalParser
import com.nexus.voice.local.ToolCall
import com.nexus.voice.local.Tools
import com.nexus.voice.local.LocalBrain
import java.util.Locale

/**
 * Wake -> listen -> ask LLM -> speak. Sentences are spoken as they stream in,
 * so the answer starts while the model is still writing.
 */
class VoiceFlow(private val context: Context) {

    var onLine: (String) -> Unit = {}

    /** El wake suelta el micrófono antes del STT y lo recupera al terminar el TTS. */
    var onFlowStart: () -> Unit = {}
    var onFlowEnd: () -> Unit = {}

    private var speaking = 0
    private var flowEnded = false
    private var lastText = ""
    private var cachedWords: String? = null

    private val main = Handler(Looper.getMainLooper())
    private val localActions = LocalActions(context)
    private val tools = Tools(context)
    private val piper = PiperTts(context)
    private val localStt = LocalStt(context)
    val brain = LocalBrain(context)
    private val moonshine by lazy { MoonshineStt(context) }
    // private var recognizer: SpeechRecognizer? = null   // respaldo del sistema, sin usar
    // private var tts: TextToSpeech? = null
    // private var ttsReady = false
    private var busy = false
    private val sentence = StringBuilder()
    private var silenceTimer: Runnable? = null
    private var sessionDone: ((String?) -> Unit)? = null

    init {
        piper.onLine = { line -> onLine(line) }
        localStt.onLine = { line -> onLine(line) }
        localStt.hotwords = { appWords() }
        localStt.onLevel = { level -> main.post { onLine("mic %.2f".format(level)) } }
        moonshine.onLine = { line -> onLine(line) }
        moonshine.onLevel = { level -> main.post { onLine("mic %.2f".format(level)) } }
        // nada pesado en el APK: primero se descarga, después se carga
        Thread {
            // los paquetes que faltan bajan en paralelo; la voz se carga en el primer wake
            val mujer = com.nexus.voice.Prefs.voiceMujer(context)
            val vozZip = if (mujer) "tts-es-mujer.zip" else "tts-es.zip"
            val vozDir = if (mujer) "tts-mujer" else "tts"
            val moon = com.nexus.voice.Prefs.earMoonshine(context)
            val faltan = buildList {
                if (!com.nexus.voice.local.Downloads.ready(context, vozDir)) add(vozZip)
                if (!moon && !com.nexus.voice.local.Downloads.ready(context, "stt")) add("stt-es.zip")
            }
            com.nexus.voice.local.Downloads.prefetch(context, faltan, onLine)
            prepareVoice()
            // el oído se carga al arrancar y queda en memoria: el primer "ivy" no espera
            if (moon) moonshine.load() else if (com.nexus.voice.local.Downloads.zip(context, "stt-es.zip", "stt", onLine)) localStt.load()
        }.start()
    }

    /** El oído activo según Prefs: moonshine (32 MB) o kroko (114 MB). */
    private fun ear(): Ear = if (com.nexus.voice.Prefs.earMoonshine(context)) moonshine else localStt

    /** Cambió el oído en Ajustes: carga el nuevo sin descargar el que no se usa. */
    fun syncEar() {
        Thread {
            if (com.nexus.voice.Prefs.earMoonshine(context)) {
                moonshine.load()
            } else if (com.nexus.voice.local.Downloads.zip(context, "stt-es.zip", "stt", onLine)) {
                localStt.load()
            }
        }.start()
    }

    private var loadedMujer: Boolean? = null
    private var loadingVoice = false

    /** Descarga la voz elegida sin cargarla: la carga espera al primer wake. */
    @Synchronized
    fun prepareVoice() {
        if (piper.ready || piper.loading) return
        val mujer = com.nexus.voice.Prefs.voiceMujer(context)
        val zip = if (mujer) "tts-es-mujer.zip" else "tts-es.zip"
        val folder = if (mujer) "tts-mujer" else "tts"
        com.nexus.voice.local.Downloads.zip(context, zip, folder, onLine)
    }

    private fun ensureVoiceLoading() {
        if (!piper.ready && !piper.loading) Thread { syncVoice() }.start()
    }

    /** Descarga y carga la voz elegida en Prefs; si cambió, recarga. */
    @Synchronized
    fun syncVoice() {
        val mujer = com.nexus.voice.Prefs.voiceMujer(context)
        if (loadingVoice) return
        if (loadedMujer == mujer && (piper.ready || piper.loading)) return
        loadingVoice = true
        loadedMujer = mujer
        piper.stop()
        val zip = if (mujer) "tts-es-mujer.zip" else "tts-es.zip"
        val folder = if (mujer) "tts-mujer" else "tts"
        val ok = com.nexus.voice.local.Downloads.zip(context, zip, folder, onLine)
        if (ok) piper.load(mujer) else loadedMujer = null
        loadingVoice = false
    }

    fun handle() {
        if (busy) return
        ensureVoiceLoading()
        busy = true
        com.nexus.voice.local.AgentBusy.working = true
        sentence.setLength(0)
        piper.stop()
        onFlowStart()
        listen(onText = { text -> if (text != null) ask(text) else finish() })
    }

    /** Debug entry: same path as a spoken command, without the microphone. */
    fun runText(text: String) {
        if (busy) return
        ensureVoiceLoading()
        busy = true
        com.nexus.voice.local.AgentBusy.working = true
        sentence.setLength(0)
        piper.stop()
        onFlowStart()
        ask(text)
    }

    private fun listen(onText: (String?) -> Unit, tries: Int = 0) {
        val ear = ear()
        if (!ear.ready && tries == 0) ear.ensureLoading()
        if (!ear.ready) {
            if (tries == 0) onLine("cargando oído…")
            if (tries < 40) {
                main.postDelayed({ if (sessionDone === onText || sessionDone == null) listen(onText, tries + 1) }, 500)
            } else {
                onLine("el oído no cargó")
                finish()
            }
            return
        }
        if (true) {
            stopListening()
            sessionDone = onText
            onLine("escuchando…")
            com.nexus.voice.local.MicBus.begin()
            ear.listen(
                onPartial = { t -> main.post { onLine("tú: $t") } },
                onFinal = { t -> main.post { complete(t.ifBlank { null }) } },
                onError = { e -> main.post { onLine(e); complete(null) } },
            )
            return
        }
        onLine("oído no listo todavía")
        finish()
    }

    /* respaldo del sistema: se deja fuera para no confundir pruebas
        main.post {
            stopListening()
            val rec = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = rec
            sessionDone = onText

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }

            rec.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    onLine("no te escuché ($error)")
                    complete(null)
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    complete(text.ifEmpty { null })
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (text.isNotEmpty()) restartSilenceTimer(text, rec)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            rec.startListening(intent)
            onLine("escuchando…")
        }
    }
    */

    private fun restartSilenceTimer(text: String, rec: SpeechRecognizer) {
        silenceTimer?.let { main.removeCallbacks(it) }
        val task = Runnable {
            rec.stopListening()
            if (text.isNotBlank()) complete(text)
        }
        silenceTimer = task
        main.postDelayed(task, 2500)
    }

    private fun complete(text: String?) {
        val done = sessionDone ?: return
        sessionDone = null
        silenceTimer?.let { main.removeCallbacks(it) }
        silenceTimer = null
        done(text)
    }

    /** Sesga el reconocimiento con los nombres de apps instaladas. */
    private fun appWords(): String = cachedWords ?: run {
        val words = try {
            val pm = context.packageManager
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { it.loadLabel(pm)?.toString()?.lowercase() }
                .filter { it.length in 3..20 }
                .distinct()
                .take(60)
        } catch (e: Exception) {
            emptyList()
        }
        val line = (listOf("ivy", "whatsapp", "spotify", "youtube") + words).joinToString(" ")
        cachedWords = line
        line
    }

    private fun stopListening() {
        localStt.stop()
        moonshine.stop()
        silenceTimer?.let { main.removeCallbacks(it) }
        silenceTimer = null
        // recognizer?.destroy()   // respaldo del sistema, sin usar
        // recognizer = null
    }

    private fun ask(text: String) {
        lastText = text
        onLine("tú: $text")

        // 1. Lo que el dispositivo sabe hacer sin red ni modelo.
        LocalParser.parse(text)?.let {
            dispatch(it)
            return
        }

        // 2. Needle decide; si no está seguro, contesta la nube.
        if (!brain.ready) {
            askCloud(text)
            return
        }
        brain.route(text) { decision -> main.post { dispatch(decision) } }
    }

    /** Un solo ejecutor: local, router o nube, todo pasa por acá. */
    private fun dispatch(call: ToolCall) {
        if (call.name == LocalBrain.CLOUD || call.name == "ask_cloud") {
            askCloud(call.arg("query") ?: call.arg("request") ?: lastText)
            return
        }
        tools.run(
            call,
            speak = { line -> main.post { speak(line) } },
            done = { main.post { finish() } },
        )
    }

    private fun dispatch(decision: LocalBrain.Decision) {
        val tool = decision.tool
        if (tool == null) {
            askCloud(lastText)
            return
        }
        dispatch(ToolCall(tool, decision.args))
    }

    private fun askCloud(text: String) {
        if (!Llm.hasKey) {
            onLine("falta OPENROUTER_KEY en local.properties")
            finish()
            return
        }
        Llm.ask(
            text,
            onDelta = { delta ->
                main.post {
                    sentence.append(delta)
                    speakCompleteSentences()
                }
            },
            onDone = {
                main.post {
                    speakRemaining()
                    finish()
                }
            },
            onError = { error ->
                main.post {
                    onLine(error)
                    finish()
                }
            },
        )
    }

    private fun speakCompleteSentences() {
        var cut = -1
        for (i in sentence.indices) {
            val c = sentence[i]
            if (c == '.' || c == '!' || c == '?' || c == '\n') cut = i
        }
        if (cut >= 0) {
            val ready = sentence.substring(0, cut + 1)
            sentence.delete(0, cut + 1)
            speak(ready)
        }
    }

    private fun speakRemaining() {
        val rest = sentence.toString().trim()
        sentence.setLength(0)
        if (rest.isNotEmpty()) speak(rest)
    }

    private fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        onLine("nexus: $clean")
        if (!piper.ready) {
            onLine("voz no lista todavía")
            return
        }
        speaking++
        if (!piper.speak(clean) { main.post { spoken() } }) {
            speaking = (speaking - 1).coerceAtLeast(0)
        }
    }

    private fun spoken() {
        speaking = (speaking - 1).coerceAtLeast(0)
        maybeFlowEnd()
    }

    /** El flujo termina cuando ya no queda nada por hablar: recién ahí vuelve el wake. */
    private fun maybeFlowEnd() {
        if (!flowEnded || speaking > 0) return
        flowEnded = false
        com.nexus.voice.local.MicBus.end()
        onFlowEnd()
    }

    private fun finish() {
        stopListening()
        busy = false
        com.nexus.voice.local.AgentBusy.working = false
        onLine("listo")
        flowEnded = true
        maybeFlowEnd()
    }

    /** Mide la voz propia en el teléfono; los resultados se muestran en pantalla. */
    fun benchTts(phrases: List<String>, onResult: (List<String>) -> Unit) {
        piper.bench(phrases, onResult)
    }

    /** Oído alternativo: moonshine tiny streaming español. */
    fun benchMoonshine(onResult: (List<String>) -> Unit) {
        moonshine.onLine = { line -> onLine(line) }
        onLine("cargando moonshine…")
        moonshine.load()
        moonshine.bench(onResult)
    }

    /** Prueba con un wav real: elige el oído activo y devuelve texto y ms. */
    fun benchWav(path: String, useMoon: Boolean?, onResult: (String, Long) -> Unit) {
        // useMoon null = el oído elegido en Ajustes; si no, se fuerza para comparar
        val moon = useMoon ?: com.nexus.voice.Prefs.earMoonshine(context)
        if (moon) moonshine.load() else Thread {
            if (com.nexus.voice.local.Downloads.zip(context, "stt-es.zip", "stt", onLine)) localStt.load()
        }.start()
        Thread {
            val deadline = System.currentTimeMillis() + 180_000
            val ear = if (moon) moonshine else localStt
            while (!ear.ready && System.currentTimeMillis() < deadline) Thread.sleep(200)
            onLine("wav: oído ${if (moon) "moonshine" else "kroko"}")
            val file = java.io.File(path)
            val pcm = Wav.readFile(file)
            if (pcm == null) {
                onLine("wav: no se pudo leer $path")
                return@Thread
            }
            var peak = 0f
            for (v in pcm.second) if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
            onLine("wav: ${pcm.first} Hz, ${pcm.second.size} muestras, pico %.3f".format(peak))
            if (moon) moonshine.transcribeFile(file, onResult) else localStt.transcribeFile(file, onResult)
        }.start()
    }

    fun benchStt(onResult: (List<String>) -> Unit) {
        Thread {
            val deadline = System.currentTimeMillis() + 40_000
            while (!localStt.ready && System.currentTimeMillis() < deadline) Thread.sleep(200)
            localStt.bench(onResult)
        }.start()
    }

    companion object {
        /** Una sola instancia: si el HUD se recrea, los modelos siguen cargados. */
        @Volatile private var shared: VoiceFlow? = null

        /** true si el oído elegido ya está descargado: lo usa el wizard. */
        fun earInstalled(context: android.content.Context): Boolean =
            if (com.nexus.voice.Prefs.earMoonshine(context)) MoonshineStt.installed(context)
            else com.nexus.voice.local.Downloads.ready(context, "stt")

        fun get(context: android.content.Context): VoiceFlow = shared ?: synchronized(this) {
            shared ?: VoiceFlow(context.applicationContext).also { shared = it }
        }
    }

    fun shutdown() {
        stopListening()
        piper.close()
        localStt.close()
        moonshine.close()
        brain.close()
    }
}
