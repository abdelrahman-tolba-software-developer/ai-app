package com.bonsai.chat.speech

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** Which synthesiser reads replies aloud. Persisted in AppSettings by name. */
@Serializable
enum class VoiceMode {
    /** The operating system's voice: no download, no app RAM. */
    OS,

    /** Phonon 31m on-device, ~65 MB download, loaded only while speaking. */
    NATURAL;

    companion object {
        fun of(value: String): VoiceMode = entries.firstOrNull { it.name == value } ?: OS
    }
}

/**
 * Platform seam for the Phonon runtime. Android binds the Rust C library
 * through JNI; platforms without a runtime return a non-null
 * [unavailableReason] and are never asked to [load].
 */
interface PhononBackend {
    /** Null when the runtime can be used; otherwise a user-facing reason. */
    fun unavailableReason(): String?

    /** Load the checkpoint in [dir]. Slow (hundreds of ms); throws on failure. */
    suspend fun load(dir: String, lang: String): PhononVoice
}

/** One loaded Phonon model plus its audio output. */
interface PhononVoice {
    /**
     * Synthesise and play [text], suspending until the audio has drained.
     * Cancelling the caller must stop both synthesis and playback promptly.
     */
    suspend fun speak(text: String)

    /** Cut playback now. Safe from any thread, safe when idle. */
    fun stop()

    /** Free the model's memory. The instance is unusable afterwards. */
    suspend fun close()
}

expect fun platformPhonon(): PhononBackend

/**
 * [TtsEngine] over Phonon that only holds the model while it is useful:
 *  - **lazy load** on the first [speak], so choosing the natural voice costs
 *    nothing until a reply is actually read;
 *  - **idle unload** [idleUnloadMs] after the last utterance, so the ~95 MB
 *    the model takes while speaking is handed back to llama.cpp between replies;
 *  - [trimMemory] drops it immediately (OS memory pressure, backgrounding).
 */
class PhononTtsEngine(
    private val backend: PhononBackend,
    private val modelDir: () -> String,
    private val scope: CoroutineScope,
    private val lang: String = PhononVoicePack.LANG,
    val idleUnloadMs: Long = 30_000L,
) : TtsEngine {

    private val _speaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** True while the model is resident; exposed for tests and diagnostics. */
    val isLoaded: StateFlow<Boolean> = _loaded.asStateFlow()

    private val lock = Mutex()
    private var voice: PhononVoice? = null
    private var idleJob: Job? = null

    override suspend fun speak(text: String) {
        backend.unavailableReason()?.let { throw SpeechUnavailableException(it) }
        idleJob?.cancel()
        // Held for the whole utterance, not just the load: unload() frees the
        // native model, which must never happen under a running synthesis.
        lock.withLock {
            val v = voice ?: backend.load(modelDir(), lang).also {
                voice = it
                _loaded.value = true
            }
            _speaking.value = true
            try {
                v.speak(text)
            } finally {
                _speaking.value = false
                scheduleIdleUnload()
            }
        }
    }

    override fun stop() {
        voice?.stop()
        _speaking.value = false
    }

    /** Unload now, e.g. on a memory warning. Cuts anything playing first. */
    fun trimMemory() {
        idleJob?.cancel()
        stop()
        scope.launch { unload() }
    }

    private fun scheduleIdleUnload() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleUnloadMs)
            unload()
        }
    }

    private suspend fun unload() {
        lock.withLock {
            val v = voice ?: return
            voice = null
            _loaded.value = false
            v.close()
        }
    }
}

/**
 * The single [TtsEngine] [SpeechController] talks to. Routes each utterance to
 * the natural voice when the user chose it and the checkpoint is on disk, and
 * to the OS voice otherwise — including when Phonon fails mid-session, so a
 * broken download or a missing runtime degrades to *a* voice, never silence.
 */
class VoiceRouter(
    private val os: TtsEngine,
    private val natural: TtsEngine?,
    /** Re-read per utterance so a Settings change applies to the next reply. */
    private val useNatural: () -> Boolean,
    /** Told once per failure why the natural voice was skipped. */
    private val onFallback: (String) -> Unit = {},
) : TtsEngine {

    private val _speaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()

    override suspend fun speak(text: String) {
        _speaking.value = true
        try {
            val n = natural
            if (n != null && useNatural()) {
                try {
                    n.speak(text)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onFallback("Natural voice unavailable (${e.message ?: "error"}) — using the system voice.")
                }
            }
            os.speak(text)
        } finally {
            _speaking.value = false
        }
    }

    override fun stop() {
        natural?.stop()
        os.stop()
        _speaking.value = false
    }
}
