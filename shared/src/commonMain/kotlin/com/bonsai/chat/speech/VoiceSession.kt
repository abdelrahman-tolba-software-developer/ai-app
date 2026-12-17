package com.bonsai.chat.speech

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The four states the voice overlay can show, plus closed. */
enum class VoiceState { IDLE, LISTENING, THINKING, SPEAKING, PAUSED }

/**
 * Hands-free voice loop behind the full-screen voice overlay:
 *
 *   LISTENING --final transcript--> THINKING --answer--> SPEAKING --played out--> LISTENING
 *        \__ silence / failure / pause __> PAUSED <__ stop / no answer / interrupted __/
 *
 * Rules on top of [SpeechController]'s barge-in:
 *  - **tap interrupts.** [interrupt] while speaking cuts the voice and opens
 *    the mic at once; while thinking it cancels the turn; while listening it
 *    pauses. One gesture, always "stop what you are doing and wait for me".
 *  - **the loop only continues on success.** The mic reopens by itself only
 *    after a reply played out completely; any cut-off lands in PAUSED so a
 *    noisy room cannot keep the mic cycling.
 *  - **one turn at a time.** Answers and turn ends that arrive while the
 *    session is not waiting for them (closed, or already interrupted) are
 *    ignored, so a late reply never starts talking over a new request.
 */
class VoiceSession(
    private val speech: SpeechController,
    /** Submits a transcript as a chat turn; false when no turn could start. */
    private val send: (String) -> Boolean,
    /** Cancels the chat turn in flight. */
    private val stopGeneration: () -> Unit,
) {
    private val _state = MutableStateFlow(VoiceState.IDLE)
    val state: StateFlow<VoiceState> = _state.asStateFlow()

    private val _transcript = MutableStateFlow("")

    /** What the user said: live partials while listening, then the final text. */
    val transcript: StateFlow<String> = _transcript.asStateFlow()

    private val _reply = MutableStateFlow("")

    /** The answer being (or last) read aloud. */
    val reply: StateFlow<String> = _reply.asStateFlow()

    val isOpen: Boolean get() = _state.value != VoiceState.IDLE

    /** True between sending a transcript and that turn ending. */
    private var awaitingTurn = false

    /** Bumped on every listen; stale onEnd callbacks compare against it. */
    private var listenGeneration = 0

    fun open() {
        if (isOpen) return
        listen()
    }

    /** Leave voice mode entirely: mic closed, voice cut, turn cancelled. */
    fun close() {
        if (!isOpen) return
        _state.value = VoiceState.IDLE
        if (awaitingTurn) {
            awaitingTurn = false
            stopGeneration()
        }
        speech.stopListening()
        speech.stopSpeaking()
        _transcript.value = ""
        _reply.value = ""
    }

    /** The big button / tap-anywhere gesture. */
    fun interrupt() {
        when (_state.value) {
            VoiceState.SPEAKING -> listen()
            VoiceState.LISTENING -> pause()
            VoiceState.THINKING -> {
                awaitingTurn = false
                stopGeneration()
                _state.value = VoiceState.PAUSED
            }
            VoiceState.PAUSED -> listen()
            VoiceState.IDLE -> Unit
        }
    }

    fun pause() {
        if (!isOpen) return
        _state.value = VoiceState.PAUSED
        speech.stopListening()
        speech.stopSpeaking()
    }

    /**
     * Wired to ChatViewModel's turn end. [answer] is blank when the turn
     * failed, was stopped, or died mid-thinking.
     */
    fun onTurnEnded(answer: String) {
        if (!awaitingTurn || !isOpen) return
        awaitingTurn = false
        if (answer.isBlank()) {
            _state.value = VoiceState.PAUSED
            speech.postNotice("No answer to read — tap the mic to try again.")
            return
        }
        _reply.value = answer
        _state.value = VoiceState.SPEAKING
        speech.speakNow(answer) { completed ->
            // A barge-in has already moved the state on; only a reply that
            // played out (and is still the one on screen) loops back.
            if (_state.value != VoiceState.SPEAKING || _reply.value != answer) return@speakNow
            if (completed) listen() else _state.value = VoiceState.PAUSED
        }
    }

    private fun listen() {
        val generation = ++listenGeneration
        var heard = false
        _transcript.value = ""
        _state.value = VoiceState.LISTENING
        speech.startListening(
            onPartial = { _transcript.value = it },
            onResult = { text ->
                heard = true
                _transcript.value = text
                _reply.value = ""
                awaitingTurn = true
                _state.value = VoiceState.THINKING
                if (!send(text)) {
                    // no model on disk: the caller has said why
                    awaitingTurn = false
                    _state.value = VoiceState.PAUSED
                }
            },
            onEnd = {
                // silence, failure, timeout or an explicit stop with nothing
                // heard: wait for the user instead of reopening the mic
                if (!heard && generation == listenGeneration && _state.value == VoiceState.LISTENING) {
                    _state.value = VoiceState.PAUSED
                }
            },
        )
    }
}
