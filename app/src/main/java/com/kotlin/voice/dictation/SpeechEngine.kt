package com.kotlin.voice.dictation

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** The slice of [SpeechRecognizer] dictation needs; an interface so tests can drive it by hand. */
interface SpeechEngine {
    fun isAvailable(): Boolean

    /**
     * Starts one recognition session. Results and errors arrive on [listener]. [formatting] asks the
     * engine for its own capitals and punctuation (Android 13+, where the engine supports it).
     */
    fun start(listener: RecognitionListener, languageTag: String, preferOffline: Boolean, formatting: Boolean)

    /** Ends the session without delivering a result. */
    fun cancel()

    /** Drops the underlying recognizer; the next [start] creates a fresh one. */
    fun reset()
}

class AndroidSpeechEngine(context: Context) : SpeechEngine {

    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null

    override fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(appContext)

    override fun start(
        listener: RecognitionListener,
        languageTag: String,
        preferOffline: Boolean,
        formatting: Boolean,
    ) {
        val active = recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also { recognizer = it }
        active.setRecognitionListener(listener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Some recognition services reject requests that don't identify the caller.
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            // Hints only: many engines ignore them, which is why dictation restarts by itself.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
            if (formatting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            }
            if (preferOffline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        active.startListening(intent)
    }

    override fun cancel() {
        recognizer?.cancel()
    }

    override fun reset() {
        recognizer?.destroy()
        recognizer = null
    }

    private companion object {
        const val SILENCE_MS = 4_000L
    }
}
