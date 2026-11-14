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
import com.nexus.voice.local.LocalBrain
import java.util.Locale
import org.json.JSONObject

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

    private val main = Handler(Looper.getMainLooper())
    private val localActions = LocalActions(context)
    val brain = LocalBrain(context)
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var busy = false
    private val sentence = StringBuilder()
    private var silenceTimer: Runnable? = null
    private var sessionDone: ((String?) -> Unit)? = null

    init {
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
        onFlowStart()
        listen { text -> if (text != null) ask(text) else finish() }
    }

    /** Debug entry: same path as a spoken command, without the microphone. */
    fun runText(text: String) {
        if (busy) return
        busy = true
        com.nexus.voice.local.AgentBusy.working = true
        sentence.setLength(0)
        onFlowStart()
        ask(text)
    }

    private fun listen(onText: (String?) -> Unit) {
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

    private fun stopListening() {
        silenceTimer?.let { main.removeCallbacks(it) }
        silenceTimer = null
        recognizer?.destroy()
        recognizer = null
    }

    private fun ask(text: String) {
        onLine("tú: $text")

        // Device actions never touch the network.
        val local = localActions.handle(text)
        if (local != null) {
            speak(local)
            finish()
            return
        }

        // Local 270M picks the tool; escalation when it cannot.
        if (!brain.ready) {
            askCloud(text)
            return
        }
        brain.route(text) { decision -> main.post { dispatch(decision, text) } }
    }

    private fun dispatch(decision: LocalBrain.Decision, text: String) {
        when {
            decision.tool == "open_app" -> {
                val name = arg(decision.args, "name")
                if (name.isNullOrBlank()) askCloud(text) else {
                    speak(localActions.openApp(name))
                    finish()
                }
            }

            decision.tool == "flashlight" -> {
                val on = arg(decision.args, "on")?.toBooleanStrictOrNull() ?: true
                speak(localActions.torch(on))
                finish()
            }

            decision.tool == "set_rotation" -> {
                val on = arg(decision.args, "on")?.toBooleanStrictOrNull() ?: true
                speak(localActions.rotation(on))
                finish()
            }

            decision.tool == "take_photo" -> {
                speak(localActions.photo())
                finish()
            }

            else -> askCloud(text)
        }
    }

    private fun arg(json: String, key: String): String? = try {
        JSONObject(json).optString(key).ifBlank { null }
    } catch (e: Exception) {
        null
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

    fun shutdown() {
        stopListening()
        brain.close()
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }
}
