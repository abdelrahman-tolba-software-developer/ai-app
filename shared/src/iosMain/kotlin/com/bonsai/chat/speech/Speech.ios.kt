package com.bonsai.chat.speech

import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDefaultToSpeaker
import platform.AVFAudio.AVAudioSessionCategoryPlayAndRecord
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechUtterance
import platform.Foundation.NSLocale
import platform.Speech.SFSpeechAudioBufferRecognitionRequest
import platform.Speech.SFSpeechRecognizer
import platform.Speech.SFSpeechRecognizerAuthorizationStatus

/**
 * iOS voice I/O on the OS stack.
 *
 * Two constraints shape this file:
 *
 * 1. **Kotlin/Native cannot implement an Objective-C protocol**, so
 *    `AVSpeechSynthesizerDelegate` is not an option. Playback end is detected by
 *    polling `isSpeaking` — invisible to a listener at 80 ms, and it keeps the
 *    whole feature inside the shared module instead of needing Swift glue.
 *    Recognition *is* block-based (`recognitionTaskWithRequest:resultHandler:`),
 *    so its results arrive through a real callback.
 *
 * 2. **Local only.** On-device recognition is requested whenever the device
 *    supports it, and a device that cannot do it is told so rather than quietly
 *    uploading the audio.
 */

@OptIn(ExperimentalForeignApi::class)
actual fun platformTts(): TtsEngine = IosTtsEngine()

@OptIn(ExperimentalForeignApi::class)
actual fun platformStt(): SttEngine = IosSttEngine()

/** How long to wait for `isSpeaking` to flip true after queueing an utterance. */
private const val START_GRACE_MS = 1_200L

/** How often the dictation watcher checks whether speech has trailed off. */
private const val SILENCE_POLL_MS = 150L

/** Quiet spell that counts as "the user has finished the sentence". */
private const val TRAILING_SILENCE_MS = 900L

/** How long to wait for the recognizer's own final transcript after endAudio. */
private const val FINAL_GRACE_MS = 800L

@OptIn(ExperimentalForeignApi::class)
private class IosTtsEngine : TtsEngine {
    private val _speaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val synth = AVSpeechSynthesizer()
    private val voice: AVSpeechSynthesisVoice? = AVSpeechSynthesisVoice.voiceWithLanguage(SPEECH_LANGUAGE)

    override suspend fun speak(text: String) {
        // The default session category obeys the ringer switch, which would make
        // replies silent on a phone set to vibrate.
        useVoiceSession()
        val utterance = AVSpeechUtterance.speechUtteranceWithString(text)
        voice?.let { utterance.voice = it }
        // 0.5 is the OS default; slightly slower is noticeably clearer for prose.
        utterance.rate = 0.46f
        synth.speakUtterance(utterance)
        _speaking.value = true
        try {
            var waited = 0L
            while (isActive() && waited < START_GRACE_MS && !synth.speaking) {
                delay(40)
                waited += 40
            }
            while (isActive() && synth.speaking) delay(80)
        } finally {
            // Cancellation must not leave audio playing behind the caller's back.
            if (!isActive() && synth.speaking) {
                synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
            }
            if (!synth.speaking) _speaking.value = false
        }
    }

    override fun stop() {
        synth.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        _speaking.value = false
    }

    private suspend fun isActive(): Boolean = coroutineContext.isActive
}

@OptIn(ExperimentalForeignApi::class)
private class IosSttEngine : SttEngine {
    private val _listening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _listening.asStateFlow()

    /**
     * The binding types `initWithLocale:` as returning non-nil, but Apple hands
     * back nil when the locale has no recognizer, so a failed construction
     * surfaces as a [SttEvent.Failed] instead of a crash.
     */
    private val recognizer: SFSpeechRecognizer? by lazy {
        runCatching { SFSpeechRecognizer(NSLocale(localeIdentifier = SPEECH_LANGUAGE)) }.getOrNull()
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun listen(): Flow<SttEvent> = callbackFlow {
        val rec = recognizer
        if (rec == null) {
            trySend(SttEvent.Failed("This device has no English on-device voice. Enable dictation in Settings."))
            return@callbackFlow
        }
        // Checked before any permission prompt: asking for the microphone on a
        // phone that cannot transcribe locally is a bad trade.
        if (!rec.supportsOnDeviceRecognition) {
            trySend(SttEvent.Failed("On-device English dictation is off. Enable it in Settings > General > Keyboard > Dictation."))
            return@callbackFlow
        }
        if (!rec.available) {
            trySend(SttEvent.Failed("The Apple speech service is busy or off — try again in a moment."))
            return@callbackFlow
        }
        if (!awaitSpeechAuth()) {
            trySend(SttEvent.Failed("Allow Speech Recognition in Settings > Privacy & Security > Speech Recognition."))
            return@callbackFlow
        }
        if (!awaitMicAuth()) {
            trySend(SttEvent.Failed("Allow the microphone in Settings > Privacy & Security > Microphone."))
            return@callbackFlow
        }

        useVoiceSession()
        val engine = AVAudioEngine()
        val input = engine.inputNode
        val request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        // Local only: never fall back to Apple's servers.
        request.requiresOnDeviceRecognition = true

        val format = input.inputFormatForBus(0u)
        input.installTapOnBus(0u, 1024u, format) { buffer, _ ->
            buffer?.let { request.appendAudioPCMBuffer(it) }
        }
        engine.prepare()
        if (!engine.startAndReturnError(null)) {
            runCatching { input.removeTapOnBus(0u) }
            trySend(SttEvent.Failed("Could not open the microphone — close other audio apps and try again."))
            return@callbackFlow
        }
        _listening.value = true

        // On-device recognition regularly never marks a result final, which left
        // the mic open until the controller's 25 s cap while the user waited for
        // a reply. Watch the partials instead: once speech has trailed off, end
        // the audio and, failing a real final, promote the best partial.
        var lastSpeechAt = 0L
        var bestPartial = ""
        var settled = false

        val task = rec.recognitionTaskWithRequest(request) { result, error ->
            when {
                result != null -> {
                    val text = result.bestTranscription.formattedString
                    if (result.final) {
                        settled = true
                        trySend(SttEvent.Final(text))
                    } else {
                        bestPartial = text
                        lastSpeechAt = currentTimeMillis()
                        trySend(SttEvent.Partial(text))
                    }
                }

                error != null -> trySend(SttEvent.Failed(recognitionMessage(error.code.toInt())))
            }
        }

        launch {
            while (isActive) {
                delay(SILENCE_POLL_MS)
                if (settled || lastSpeechAt == 0L) continue
                if (currentTimeMillis() - lastSpeechAt < TRAILING_SILENCE_MS) continue
                runCatching { request.endAudio() }
                var waited = 0L
                while (isActive && !settled && waited < FINAL_GRACE_MS) {
                    delay(60)
                    waited += 60
                }
                if (!settled && bestPartial.isNotBlank()) {
                    settled = true
                    trySend(SttEvent.Final(bestPartial))
                }
                break
            }
        }

        awaitClose {
            _listening.value = false
            runCatching { task.finish() }
            runCatching { request.endAudio() }
            runCatching { input.removeTapOnBus(0u) }
            // Starting the engine activates the session; there is no setActive on
            // this platform binding, and stop() is what releases the mic.
            runCatching { engine.stop() }
        }
    }

    /** `SFSpeechRecognizer` authorization arrives through a block, not a delegate. */
    private suspend fun awaitSpeechAuth(): Boolean = suspendCancellableCoroutine { cont ->
        SFSpeechRecognizer.requestAuthorization { status ->
            cont.resume(status == SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusAuthorized)
        }
    }

    @Suppress("DEPRECATION") // AVAudioApplication needs iOS 17; this app targets 15
    private suspend fun awaitMicAuth(): Boolean = suspendCancellableCoroutine { cont ->
        AVAudioSession.sharedInstance().requestRecordPermission { granted -> cont.resume(granted) }
    }
}

/**
 * Put the shared audio session in the one category the voice loop needs.
 *
 * Speaking and listening used to switch between `Playback` and `Record` on
 * every hand-off, and each switch rerouted the audio — audible as a cut
 * between the end of a reply and the mic reopening. `PlayAndRecord` serves
 * both directions, and `DefaultToSpeaker` keeps replies off the earpiece.
 *
 * No `setActive` call: this platform binding does not expose it, and
 * `AVAudioEngine.start()` activates the session for the record category on its
 * own. Failures are ignored because the OS rejects a category change while
 * another audio client holds the session — the engine start is the real gate.
 */
@OptIn(ExperimentalForeignApi::class)
private fun useVoiceSession() {
    val session = AVAudioSession.sharedInstance()
    runCatching {
        session.setCategory(
            AVAudioSessionCategoryPlayAndRecord,
            withOptions = AVAudioSessionCategoryOptionDefaultToSpeaker,
            error = null,
        )
    }
}

/** `SFSpeechRecognizerError` raw values plus the assistant's 1110 (no speech). */
private fun recognitionMessage(code: Int): String = when (code) {
    1, 1110 -> "Didn't catch that — tap the mic and speak clearly."
    2 -> "The speech recognizer is busy — try again."
    3 -> "Could not read the microphone audio."
    4, 5 -> "On-device dictation needs the downloaded English voice (Settings > General > Keyboard > Dictation)."
    6, 8 -> "Speech recognition is not authorized — enable it in Settings > Privacy & Security."
    7 -> "No English voice installed for dictation."
    else -> "Voice input failed (error $code)."
}
