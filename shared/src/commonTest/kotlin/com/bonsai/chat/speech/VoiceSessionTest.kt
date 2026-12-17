package com.bonsai.chat.speech

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The voice overlay's loop, run against scripted engines: what each state
 * does with a tap, that the mic only reopens after a reply fully played, and
 * that late or stray turn ends never start talking.
 */
class VoiceSessionTest {

    private class Tts : TtsEngine {
        private val _speaking = MutableStateFlow(false)
        override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()
        val spoken = mutableListOf<String>()
        var hold = false

        override suspend fun speak(text: String) {
            spoken += text
            _speaking.value = true
            try {
                if (hold) awaitCancellation()
            } finally {
                _speaking.value = false
            }
        }

        override fun stop() {
            _speaking.value = false
        }
    }

    /** Each listen() plays the next scripted session; an empty script stays open. */
    private class Stt(vararg sessions: List<SttEvent>) : SttEngine {
        private val _listening = MutableStateFlow(false)
        override val isListening: StateFlow<Boolean> = _listening.asStateFlow()
        private val queue = ArrayDeque(sessions.toList())
        var opens = 0

        override fun listen(): Flow<SttEvent> = flow {
            opens++
            _listening.value = true
            try {
                queue.removeFirstOrNull()?.forEach { emit(it) }
                awaitCancellation()
            } finally {
                _listening.value = false
            }
        }
    }

    private class Harness(val tts: Tts, val stt: Stt, val speech: SpeechController) {
        val sent = mutableListOf<String>()
        var stops = 0
        var accept = true
        val session = VoiceSession(
            speech = speech,
            send = { sent += it; accept },
            stopGeneration = { stops++ },
        )
    }

    private fun kotlinx.coroutines.test.TestScope.harness(vararg sessions: List<SttEvent>, hold: Boolean = false): Harness {
        val tts = Tts().apply { this.hold = hold }
        val stt = Stt(*sessions)
        return Harness(tts, stt, SpeechController(tts, stt, backgroundScope))
    }

    private val said = listOf(SttEvent.Partial("what's"), SttEvent.Final("what's the time"))

    @Test
    fun openListensAndAFinalTranscriptStartsATurn() = runTest {
        val h = harness(said)
        h.session.open()
        runCurrent()
        assertEquals(VoiceState.THINKING, h.session.state.value)
        assertEquals(listOf("what's the time"), h.sent)
        assertEquals("what's the time", h.session.transcript.value)
        assertFalse(h.speech.isListening.value, "the mic closes once a request is taken")
    }

    @Test
    fun answerIsSpokenThenTheMicReopens() = runTest {
        val h = harness(said, emptyList())
        h.session.open()
        runCurrent()
        h.session.onTurnEnded("It's ten past nine.")
        runCurrent()
        assertEquals(listOf("It's ten past nine."), h.tts.spoken)
        // played out completely -> hands-free loop continues
        assertEquals(VoiceState.LISTENING, h.session.state.value)
        assertEquals(2, h.stt.opens)
    }

    @Test
    fun tapWhileSpeakingInterruptsAndListens() = runTest {
        val h = harness(said, emptyList(), hold = true)
        h.session.open()
        runCurrent()
        h.session.onTurnEnded("A long answer that keeps going.")
        runCurrent()
        assertEquals(VoiceState.SPEAKING, h.session.state.value)
        assertTrue(h.tts.isSpeaking.value)

        h.session.interrupt()
        runCurrent()
        assertEquals(VoiceState.LISTENING, h.session.state.value)
        assertFalse(h.tts.isSpeaking.value, "barge-in must cut the voice")
        assertTrue(h.speech.isListening.value)
    }

    @Test
    fun tapWhileThinkingCancelsTheTurnAndIgnoresItsLateAnswer() = runTest {
        val h = harness(said)
        h.session.open()
        runCurrent()
        h.session.interrupt()
        assertEquals(1, h.stops)
        assertEquals(VoiceState.PAUSED, h.session.state.value)

        h.session.onTurnEnded("Too late.")
        runCurrent()
        assertEquals(emptyList(), h.tts.spoken, "a cancelled turn must never start talking")
        assertEquals(VoiceState.PAUSED, h.session.state.value)
    }

    @Test
    fun silenceLandsInPausedInsteadOfCycling() = runTest {
        val h = harness(listOf(SttEvent.Final("")))
        h.session.open()
        runCurrent()
        assertEquals(VoiceState.PAUSED, h.session.state.value)
        assertEquals(emptyList(), h.sent)
        assertEquals(1, h.stt.opens)
    }

    @Test
    fun failedTurnPausesWithANotice() = runTest {
        val h = harness(said)
        h.session.open()
        runCurrent()
        h.session.onTurnEnded("")
        runCurrent()
        assertEquals(VoiceState.PAUSED, h.session.state.value)
        assertTrue(h.speech.notice.value!!.contains("No answer"))
    }

    @Test
    fun refusedSendPausesRatherThanWaitingForever() = runTest {
        val h = harness(said)
        h.accept = false
        h.session.open()
        runCurrent()
        assertEquals(VoiceState.PAUSED, h.session.state.value)
        h.session.onTurnEnded("stray")
        runCurrent()
        assertEquals(emptyList(), h.tts.spoken)
    }

    @Test
    fun closeShutsEverythingAndCancelsTheTurn() = runTest {
        val h = harness(said)
        h.session.open()
        runCurrent()
        h.session.close()
        runCurrent()
        assertEquals(VoiceState.IDLE, h.session.state.value)
        assertEquals(1, h.stops)
        assertFalse(h.speech.isListening.value)
        assertEquals("", h.session.transcript.value)
    }

    @Test
    fun turnEndsOutsideVoiceModeAreIgnored() = runTest {
        val h = harness()
        h.session.onTurnEnded("typed reply")
        runCurrent()
        assertEquals(VoiceState.IDLE, h.session.state.value)
        assertEquals(emptyList(), h.tts.spoken)
    }

    @Test
    fun pausedTapReopensTheMic() = runTest {
        val h = harness(listOf(SttEvent.Final("")), emptyList())
        h.session.open()
        runCurrent()
        assertEquals(VoiceState.PAUSED, h.session.state.value)
        h.session.interrupt()
        runCurrent()
        assertEquals(VoiceState.LISTENING, h.session.state.value)
        assertEquals(2, h.stt.opens)
    }

    @Test
    fun captionTracksTheChunkBeingRead() = runTest {
        val h = harness(said, hold = true)
        h.session.open()
        runCurrent()
        h.session.onTurnEnded("First sentence here.")
        runCurrent()
        assertEquals("First sentence here.", h.speech.caption.value)
        h.session.close()
        runCurrent()
        assertEquals(null, h.speech.caption.value)
    }
}
