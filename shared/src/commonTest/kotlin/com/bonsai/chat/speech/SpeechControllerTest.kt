package com.bonsai.chat.speech

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The rules [SpeechController] exists to enforce, run against fake engines:
 * barge-in in both directions, one reply at a time, the mic never outliving its
 * session, and failures landing as text instead of silence.
 *
 * Two harness details matter here:
 *  - the controller's jobs live in [backgroundScope] so a still-open mic or a
 *    held utterance is cancelled when the test body ends instead of hanging it;
 *  - [runCurrent] is used rather than `advanceUntilIdle`, because the latter
 *    advances virtual time far enough to fire the 25 s mic watchdog and then
 *    reports the session as already closed. Time is only advanced on purpose.
 */
class SpeechControllerTest {

    private class FakeTts : TtsEngine {
        private val _speaking = MutableStateFlow(false)
        override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()

        val spoken = mutableListOf<String>()
        var stopCount = 0

        /** true = never finish on its own, so preemption has to be tested. */
        var hold = false
        var unavailable: String? = null

        override suspend fun speak(text: String) {
            unavailable?.let { throw SpeechUnavailableException(it) }
            spoken += text
            _speaking.value = true
            if (hold) awaitCancellation()
            _speaking.value = false
        }

        override fun stop() {
            stopCount++
            _speaking.value = false
        }
    }

    /** Emits [events], then stays open until the collector cancels it. */
    private class FakeStt(private val events: List<SttEvent> = emptyList()) : SttEngine {
        private val _listening = MutableStateFlow(false)
        override val isListening: StateFlow<Boolean> = _listening.asStateFlow()

        var opens = 0
        var closes = 0

        override fun listen(): Flow<SttEvent> = flow {
            opens++
            _listening.value = true
            try {
                events.forEach { emit(it) }
                awaitCancellation()
            } finally {
                closes++
                _listening.value = false
            }
        }
    }

    // ---- speaking -----------------------------------------------------------

    @Test
    fun autoSpeakOffStaysSilent() = runTest {
        val tts = FakeTts()
        val c = SpeechController(tts, FakeStt(), backgroundScope)
        c.speakReply("Hello there.")
        runCurrent()
        assertEquals(emptyList(), tts.spoken)
    }

    @Test
    fun autoSpeakOnReadsTheFinishedReply() = runTest {
        val tts = FakeTts()
        val c = SpeechController(tts, FakeStt(), backgroundScope).apply { autoSpeak = true }
        c.speakReply("Hello there. Nice to meet you.")
        runCurrent()
        assertEquals(listOf("Hello there. Nice to meet you."), tts.spoken)
    }

    @Test
    fun markdownIsStrippedBeforeAnythingIsSaid() = runTest {
        val tts = FakeTts()
        val c = SpeechController(tts, FakeStt(), backgroundScope)
        c.speakNow("```kotlin\nfun a() = 1\n```\nUse **this** now.")
        runCurrent()
        assertEquals(listOf("Use this now."), tts.spoken)
    }

    @Test
    fun codeOnlyReplyNoticesInsteadOfPlayingSilence() = runTest {
        val tts = FakeTts()
        val c = SpeechController(tts, FakeStt(), backgroundScope)
        c.speakNow("```\nprintln(1)\n```")
        runCurrent()
        assertEquals(emptyList(), tts.spoken)
        assertTrue(c.notice.value!!.contains("Nothing to read aloud"))
    }

    @Test
    fun newReplyCutsOffTheOnePlaying() = runTest {
        val tts = FakeTts().apply { hold = true }
        val c = SpeechController(tts, FakeStt(), backgroundScope)
        c.speakNow("First reply.")
        runCurrent()
        assertTrue(tts.isSpeaking.value)
        val stopsBefore = tts.stopCount
        c.speakNow("Second reply.")
        runCurrent()
        // Preemption must explicitly cut the audio: cancelling the coroutine on
        // its own would leave the OS speaking.
        assertTrue(tts.stopCount > stopsBefore, "expected the playing utterance to be stopped")
        assertEquals(listOf("First reply.", "Second reply."), tts.spoken)
    }

    @Test
    fun unavailableVoiceBecomesANotice() = runTest {
        val tts = FakeTts().apply { unavailable = "Install the English voice." }
        val c = SpeechController(tts, FakeStt(), backgroundScope)
        c.speakNow("Anything at all.")
        runCurrent()
        assertEquals("Install the English voice.", c.notice.value)
    }

    @Test
    fun onlyThePlayingReplyReportsItselfAsPlaying() = runTest {
        val tts = FakeTts().apply { hold = true }
        val c = SpeechController(tts, FakeStt(), backgroundScope)
        c.speakNow("Only this one.")
        runCurrent()
        assertTrue(c.isSpeakingThis("Only this one."))
        assertFalse(c.isSpeakingThis("Another reply."))
        c.stopSpeaking()
        runCurrent()
        assertFalse(c.isSpeakingThis("Only this one."))
    }

    // ---- listening ----------------------------------------------------------

    @Test
    fun startingDictationStopsPlayback() = runTest {
        val tts = FakeTts().apply { hold = true }
        val c = SpeechController(tts, FakeStt(), backgroundScope)
        c.speakNow("Talking to myself.")
        runCurrent()
        val stopsBefore = tts.stopCount
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        // Otherwise the recognizer transcribes the model's own voice back at it.
        assertTrue(tts.stopCount > stopsBefore, "dictation must cut playback")
        assertFalse(tts.isSpeaking.value)
    }

    @Test
    fun partialsThenFinalReachTheComposer() = runTest {
        val stt = FakeStt(
            listOf(
                SttEvent.Partial("hello"),
                SttEvent.Partial("hello world"),
                SttEvent.Final("hello world"),
            ),
        )
        var partial = ""
        var result: String? = null
        val c = SpeechController(FakeTts(), stt, backgroundScope)
        c.startListening(onPartial = { partial = it }, onResult = { result = it })
        runCurrent()
        assertEquals("hello world", partial)
        assertEquals("hello world", result)
        assertEquals(1, stt.closes, "a finished session must close the mic")
        assertFalse(c.isListening.value)
    }

    @Test
    fun emptyTranscriptBecomesANoticeNotAText() = runTest {
        val stt = FakeStt(listOf(SttEvent.Final("   ")))
        var result: String? = null
        val c = SpeechController(FakeTts(), stt, backgroundScope)
        c.startListening(onPartial = {}, onResult = { result = it })
        runCurrent()
        assertNull(result)
        assertTrue(c.notice.value!!.contains("Didn't catch that"))
        assertEquals(1, stt.closes)
    }

    @Test
    fun failureClosesTheMicAndSaysWhy() = runTest {
        val stt = FakeStt(listOf(SttEvent.Failed("Microphone is busy")))
        val c = SpeechController(FakeTts(), stt, backgroundScope)
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        assertEquals("Microphone is busy", c.notice.value)
        assertEquals(1, stt.closes)
        assertFalse(c.isListening.value)
    }

    @Test
    fun watchdogClosesAMicThatNeverYields() = runTest {
        val stt = FakeStt()
        val c = SpeechController(FakeTts(), stt, backgroundScope, listenTimeoutMs = 500L)
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        assertTrue(c.isListening.value)
        advanceTimeBy(600L)
        // A hot mic is a battery and trust problem, not a UI glitch.
        assertEquals(1, stt.closes)
        assertFalse(c.isListening.value)
        assertTrue(c.notice.value!!.contains("too long"))
    }

    @Test
    fun micStaysOpenUntilTheWatchdogFires() = runTest {
        val stt = FakeStt()
        val c = SpeechController(FakeTts(), stt, backgroundScope, listenTimeoutMs = 5_000L)
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        advanceTimeBy(4_000L)
        assertEquals(0, stt.closes)
        assertTrue(c.isListening.value)
    }

    @Test
    fun tappingTheMicTwiceClosesIt() = runTest {
        val stt = FakeStt()
        val c = SpeechController(FakeTts(), stt, backgroundScope)
        c.toggleListening(onPartial = {}, onResult = {})
        runCurrent()
        assertTrue(c.isListening.value)
        c.toggleListening(onPartial = {}, onResult = {})
        runCurrent()
        assertFalse(c.isListening.value)
        assertEquals(1, stt.opens)
        assertEquals(1, stt.closes)
    }

    @Test
    fun aSecondStartDoesNotOpenAnotherSession() = runTest {
        val stt = FakeStt()
        val c = SpeechController(FakeTts(), stt, backgroundScope)
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        assertEquals(1, stt.opens)
    }

    @Test
    fun releaseShutsBothDirectionsDown() = runTest {
        val tts = FakeTts().apply { hold = true }
        val stt = FakeStt()
        val c = SpeechController(tts, stt, backgroundScope)
        c.speakNow("Still going.")
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        c.release()
        runCurrent()
        assertFalse(c.isListening.value)
        assertFalse(c.isSpeaking.value)
        assertEquals(1, stt.closes)
    }

    @Test
    fun noticeIsOneShot() = runTest {
        val stt = FakeStt(listOf(SttEvent.Failed("Nope")))
        val c = SpeechController(FakeTts(), stt, backgroundScope)
        c.startListening(onPartial = {}, onResult = {})
        runCurrent()
        assertEquals("Nope", c.notice.value)
        c.consumeNotice()
        assertNull(c.notice.value)
    }
}
