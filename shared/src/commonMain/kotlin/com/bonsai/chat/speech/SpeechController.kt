package com.bonsai.chat.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the two OS voice engines and the rules for using them together.
 *
 * The rules are the reason this class exists rather than the UI calling the
 * engines directly:
 *  - **barge-in, both ways.** Listening cancels playback and vice versa, or the
 *    recognizer transcribes the model's own voice back at it.
 *  - **one reply at a time.** A new [speakNow] preempts the utterance still
 *    playing instead of queueing behind it.
 *  - **the mic cannot be left open.** A recognition session that never yields a
 *    result is ended by [listenTimeoutMs], because a hot mic is a battery and
 *    trust problem, not a UI glitch.
 *  - **an empty transcript is not text.** Dictation that heard nothing clears
 *    into a notice instead of dropping a blank string into the composer.
 *
 * Engines arrive as interfaces, so every rule above is unit-testable with
 * fakes on the JVM.
 */
class SpeechController(
    private val tts: TtsEngine,
    private val stt: SttEngine,
    private val scope: CoroutineScope,
    /** Hard cap on one dictation session. */
    val listenTimeoutMs: Long = 25_000L,
) {
    val isSpeaking: StateFlow<Boolean> = tts.isSpeaking
    val isListening: StateFlow<Boolean> = stt.isListening

    private val _notice = MutableStateFlow<String?>(null)

    /** One-shot message for the UI to show as a toast/snackbar. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _caption = MutableStateFlow<String?>(null)

    /** The chunk being read right now, for live captions; null when silent. */
    val caption: StateFlow<String?> = _caption.asStateFlow()

    /** Mirrors `AppSettings.autoSpeakReplies`; set by AppGraph on every save. */
    var autoSpeak: Boolean = false

    /** Last text handed to the engine, so the UI can label the playing bubble. */
    private var speaking: String? = null

    private var speakJob: Job? = null
    private var listenJob: Job? = null

    /** Read a finished assistant reply aloud if the user asked for that. */
    fun speakReply(text: String) {
        if (autoSpeak) speakNow(text)
    }

    /** Is [text] the thing currently being read? Drives the bubble's stop icon. */
    fun isSpeakingThis(text: String): Boolean = isSpeaking.value && speaking == text

    /**
     * Read [raw] aloud, preempting anything already playing. [onFinished] gets
     * `true` only when every chunk played out; a barge-in, [stopSpeaking] or a
     * missing voice reports `false`, so a hands-free loop knows whether to
     * reopen the mic or wait for the user.
     */
    fun speakNow(raw: String, onFinished: ((completed: Boolean) -> Unit)? = null) {
        val chunks = speechChunks(raw)
        if (chunks.isEmpty()) {
            // code-only or markdown-only reply: say nothing rather than silence
            _notice.value = "Nothing to read aloud in that reply."
            onFinished?.invoke(false)
            return
        }
        stopListening()
        cancelSpeech()
        speaking = raw
        speakJob = scope.launch {
            var completed = false
            try {
                chunks.forEach {
                    _caption.value = it
                    tts.speak(it)
                }
                completed = true
            } catch (e: SpeechUnavailableException) {
                _notice.value = e.message ?: "This device has no English voice installed."
            } finally {
                // Only clear state this job still owns: a preempting speakNow
                // has already installed its own text and caption.
                if (speakJob === coroutineContext[Job]) {
                    speaking = null
                    _caption.value = null
                }
                onFinished?.invoke(completed)
            }
        }
    }

    fun stopSpeaking() = cancelSpeech()

    /** Surface [message] through the same channel as the controller's own notices. */
    fun postNotice(message: String) {
        _notice.value = message
    }

    /**
     * Open the mic. [onPartial] replaces the live draft, [onResult] receives the
     * accepted transcript (only when there was one). [onEnd] fires once when the
     * session closes for any reason — result, silence, failure, timeout or a
     * [stopListening] — after [onResult] when there was one.
     */
    fun startListening(
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onEnd: () -> Unit = {},
    ) {
        // `isListening` only flips true once the platform audio engine has
        // started, so a second call in that window would open a competing mic
        // session. The job itself is the synchronous guard.
        if (isListening.value || listenJob?.isActive == true) return
        cancelSpeech()
        val job = scope.launch {
            launch {
                delay(listenTimeoutMs)
                _notice.value = "That took too long — the mic is off."
                stopListening()
            }
            stt.listen().collect { event ->
                when (event) {
                    is SttEvent.Partial -> if (event.text.isNotBlank()) onPartial(event.text)

                    is SttEvent.Final -> {
                        val text = event.text.trim()
                        if (text.isEmpty()) {
                            _notice.value = "Didn't catch that — tap the mic and try again."
                        } else {
                            onResult(text)
                        }
                        stopListening()
                    }

                    is SttEvent.Failed -> {
                        _notice.value = event.message
                        stopListening()
                    }
                }
            }
        }
        listenJob = job
        // Fires on every exit path, cancellation included, exactly once.
        job.invokeOnCompletion { onEnd() }
    }

    fun stopListening() {
        listenJob?.cancel()
        listenJob = null
    }

    /** Mic button behaviour: tap to start, tap again to stop. */
    fun toggleListening(onPartial: (String) -> Unit, onResult: (String) -> Unit) {
        if (isListening.value) stopListening() else startListening(onPartial, onResult)
    }

    fun consumeNotice() {
        _notice.value = null
    }

    /** Release the OS engines (called when the app is torn down / backgrounded). */
    fun release() {
        stopListening()
        cancelSpeech()
    }

    private fun cancelSpeech() {
        speakJob?.cancel()
        speakJob = null
        speaking = null
        _caption.value = null
        tts.stop()
    }
}
