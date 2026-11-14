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
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var busy = false
    private val sentence = StringBuilder()
    private var silenceTimer: Runnable? = null
    private var sessionDone: ((String?) -> Unit)? = null

    init {
        piper.onLine = { line -> onLine(line) }
        piper.load()
        localStt.onLine = { line -> onLine(line) }
        localStt.hotwords = { appWords() }
        localStt.load()
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.setSpeechRate(1.0f)
                tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        com.nexus.voice.local.AgentSpeech.active = true
                    }

                    override fun onDone(utteranceId: String?) {
                        com.nexus.voice.local.AgentSpeech.active = false
                        main.post { spoken() }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        com.nexus.voice.local.AgentSpeech.active = false
                        main.post { spoken() }
                    }
                })
            }
        }
    }

    fun handle() {
        if (busy) return
        busy = true
        com.nexus.voice.local.AgentBusy.working = true
        sentence.setLength(0)
        piper.stop()
        onFlowStart()
        listen { text -> if (text != null) ask(text) else finish() }
    }

    /** Debug entry: same path as a spoken command, without the microphone. */
    fun runText(text: String) {
        if (busy) return
        busy = true
        com.nexus.voice.local.AgentBusy.working = true
        sentence.setLength(0)
        piper.stop()
        onFlowStart()
        ask(text)
    }

    private fun listen(onText: (String?) -> Unit) {
        if (localStt.ready) {
            stopListening()
            sessionDone = onText
            onLine("escuchando…")
            localStt.listen(
                onPartial = { t -> main.post { onLine("tú: $t") } },
                onFinal = { t -> main.post { complete(t.ifBlank { null }) } },
                onError = { e -> main.post { onLine(e); complete(null) } },
            )
            return
        }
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
        silenceTimer?.let { main.removeCallbacks(it) }
        silenceTimer = null
        recognizer?.destroy()
        recognizer = null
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
        if (piper.ready) {
            speaking++
            if (piper.speak(clean) { main.post { spoken() } }) return
            speaking = (speaking - 1).coerceAtLeast(0)
        }
        if (ttsReady) {
            speaking++
            if (tts?.speak(clean, TextToSpeech.QUEUE_ADD, null, clean.hashCode().toString()) ==
                TextToSpeech.ERROR
            ) {
                speaking = (speaking - 1).coerceAtLeast(0)
            }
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

    fun benchStt(onResult: (List<String>) -> Unit) = localStt.bench(onResult)

    fun shutdown() {
        stopListening()
        piper.close()
        localStt.close()
        brain.close()
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }
}
