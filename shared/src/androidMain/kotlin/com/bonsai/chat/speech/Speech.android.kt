package com.bonsai.chat.speech

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.bonsai.chat.platform.AndroidBootstrap
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android voice I/O on the OS stack.
 *
 * Both `TextToSpeech` and `SpeechRecognizer` are main-thread objects, so every
 * call into them is marshalled to [Dispatchers.Main]; the callbacks come back on
 * other threads, which is why the state is only ever held in thread-safe flows.
 *
 * Local-only has a hard floor here: on-device recognition arrived in API 31, so
 * older devices are told that instead of being quietly routed through Google's
 * servers.
 */

actual fun platformTts(): TtsEngine = AndroidTtsEngine(AndroidBootstrap.appContext)

actual fun platformStt(): SttEngine = AndroidSttEngine(AndroidBootstrap.appContext)

/** First release with `createOnDeviceSpeechRecognizer`. */
private const val ON_DEVICE_MIN_SDK = 31

private const val MIC_REQUEST_CODE = 0x57

/** How long to wait for the TTS service to bind. */
private const val TTS_INIT_TIMEOUT_MS = 4_000L

/** Watchdog for an utterance: base plus a generous per-character allowance. */
private const val UTTERANCE_BASE_MS = 5_000L
private const val UTTERANCE_MS_PER_CHAR = 120L
private const val UTTERANCE_MAX_MS = 120_000L

private val mainHandler = Handler(Looper.getMainLooper())

/** Runs [block] on the main thread, now if already there. Not suspending, for `awaitClose`. */
private fun onMain(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
}

private class AndroidTtsEngine(private val app: Context) : TtsEngine {
    private val _speaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private var engine: TextToSpeech? = null
    private var activeId: String? = null
    private var done: CompletableDeferred<Unit>? = null
    private var sequence = 0

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            if (utteranceId == activeId) _speaking.value = true
        }

        override fun onDone(utteranceId: String?) = finish(utteranceId)

        @Deprecated("Required by the platform API; the code-carrying overload is preferred.")
        override fun onError(utteranceId: String?) = finish(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)
    }

    /** Idempotent: the framework may reach us through both onError overloads. */
    private fun finish(utteranceId: String?) {
        if (utteranceId == null || utteranceId != activeId) return
        activeId = null
        _speaking.value = false
        done?.complete(Unit)
    }

    override suspend fun speak(text: String) {
        val tts = ensureEngine()
        val wait = CompletableDeferred<Unit>()
        done = wait
        val id = "bonsai-${++sequence}"
        activeId = id
        _speaking.value = true
        val queued = withContext(Dispatchers.Main) {
            // QUEUE_FLUSH: a new reply cuts the previous one off instead of
            // queueing behind it, which is what a barge-in has to feel like.
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null as Bundle?, id) == TextToSpeech.SUCCESS
        }
        if (!queued) {
            finish(id)
            done = null
            throw SpeechUnavailableException("Android refused to speak this reply — try again.")
        }
        val budget = (UTTERANCE_BASE_MS + text.length * UTTERANCE_MS_PER_CHAR)
            .coerceAtMost(UTTERANCE_MAX_MS)
        // Some OEM engines drop the completion callback entirely. Without a
        // watchdog the caller would wait forever with audio still running.
        if (withTimeoutOrNull(budget) { wait.await() } == null) {
            withContext(Dispatchers.Main) { runCatching { tts.stop() } }
            finish(id)
        }
        if (done === wait) done = null
    }

    override fun stop() {
        val tts = engine
        onMain { runCatching { tts?.stop() } }
        activeId?.let { finish(it) }
        done?.complete(Unit)
        done = null
    }

    private suspend fun ensureEngine(): TextToSpeech {
        engine?.let { return it }
        val ready = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            engine = TextToSpeech(app) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
        }
        val bound = withTimeoutOrNull(TTS_INIT_TIMEOUT_MS) { ready.await() } == true
        val tts = engine
        if (!bound || tts == null) {
            withContext(Dispatchers.Main) {
                runCatching { engine?.shutdown() }
                engine = null
            }
            throw SpeechUnavailableException(
                "No text-to-speech engine is available. Enable one in Settings > Accessibility > Text-to-speech.",
            )
        }
        val language = withContext(Dispatchers.Main) {
            tts.setLanguage(Locale.forLanguageTag(SPEECH_LANGUAGE))
        }
        if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
            throw SpeechUnavailableException("Install the English voice in Settings > Accessibility > Text-to-speech.")
        }
        withContext(Dispatchers.Main) {
            // USAGE_MEDIA so a reply is audible on a phone set to vibrate, which
            // ASSISTANT usage would not be.
            runCatching {
                tts.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
            }
            tts.setSpeechRate(0.95f)
            runCatching { tts.setOnUtteranceProgressListener(progress) }
        }
        return tts
    }
}

private class AndroidSttEngine(private val app: Context) : SttEngine {
    private val _listening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _listening.asStateFlow()

    init {
        ForegroundActivity.attach(app)
    }

    override fun listen(): Flow<SttEvent> = callbackFlow {
        // Capability before permission, on every platform: the microphone is not
        // worth asking for if the device cannot transcribe locally anyway.
        if (Build.VERSION.SDK_INT < ON_DEVICE_MIN_SDK) {
            trySend(SttEvent.Failed("On-device voice input needs Android 12 or newer."))
            return@callbackFlow
        }
        if (!SpeechRecognizer.isRecognitionAvailable(app) || !SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) {
            trySend(SttEvent.Failed("This device has no on-device English voice input."))
            return@callbackFlow
        }
        if (!micGranted()) {
            requestMic()
            trySend(SttEvent.Failed("Allow microphone access, then tap the mic again."))
            return@callbackFlow
        }

        var recognizer: SpeechRecognizer? = null
        val listener = object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _listening.value = true
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                _listening.value = false
                trySend(SttEvent.Failed(recognitionMessage(error)))
            }

            override fun onResults(results: Bundle?) {
                _listening.value = false
                trySend(SttEvent.Final(bestResult(results)))
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val text = bestResult(partialResults)
                if (text.isNotEmpty()) trySend(SttEvent.Partial(text))
            }

            override fun onEvent(eventType: Int, eventParams: Bundle?) = Unit
        }

        val started = withContext(Dispatchers.Main) {
            runCatching {
                // Declared non-null: a device without the service throws instead,
                // and runCatching turns that into the failure event below.
                val created = SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
                try {
                    created.setRecognitionListener(listener)
                    created.startListening(listenIntent())
                    recognizer = created
                } catch (t: Throwable) {
                    runCatching { created.destroy() }
                    throw t
                }
            }.isSuccess
        }
        if (!started) {
            trySend(SttEvent.Failed("Voice input could not start — close the recorder app and try again."))
            return@callbackFlow
        }

        awaitClose {
            _listening.value = false
            val sr = recognizer
            recognizer = null
            onMain {
                // cancel() first so the recognizer stops expecting audio before
                // destroy() tears the binder down; otherwise the framework logs a
                // spurious failure for every session.
                runCatching { sr?.cancel() }
                runCatching { sr?.destroy() }
            }
        }
    }

    private fun micGranted(): Boolean =
        app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /**
     * `Activity.requestPermissions` is the only way to raise the dialog, and it
     * needs a live Activity — [ForegroundActivity] tracks the resumed one so the
     * shared module does not need an AndroidX dependency for `ActivityCompat`.
     */
    private fun requestMic() {
        val activity = ForegroundActivity.current() ?: return
        onMain {
            runCatching { activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST_CODE) }
        }
    }

    private fun listenIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, SPEECH_LANGUAGE)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        // Local only: never fall back to the network recogniser.
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
    }

    private fun bestResult(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
}

/**
 * Keeps a handle on the resumed Activity for the runtime permission prompt.
 * Cleared on pause, so it is not a leak across backgrounding.
 */
private object ForegroundActivity {
    private var activity: Activity? = null
    private var attached = false

    fun attach(app: Context) {
        if (attached) return
        val application = app.applicationContext as? Application ?: return
        attached = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) {
                this@ForegroundActivity.activity = activity
            }

            override fun onActivityPaused(activity: Activity) {
                if (this@ForegroundActivity.activity === activity) this@ForegroundActivity.activity = null
            }

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                if (this@ForegroundActivity.activity === activity) this@ForegroundActivity.activity = null
            }
        })
    }

    fun current(): Activity? = activity
}

/** `SpeechRecognizer.ERROR_*` mapped to something a person can act on. */
private fun recognitionMessage(error: Int): String = when (error) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
        "Didn't catch that — tap the mic and speak clearly."

    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
        "Allow microphone access in Settings > Apps > bonsai > Permissions."

    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice input is busy — try again."
    SpeechRecognizer.ERROR_AUDIO -> "Could not read the microphone — is another app using it?"
    SpeechRecognizer.ERROR_CLIENT -> "Voice input was interrupted — try again."
    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
        "Voice input failed while it should have been offline — check the microphone."

    SpeechRecognizer.ERROR_SERVER -> "The system speech service rejected the request."
    else -> "Voice input failed (error $error)."
}
