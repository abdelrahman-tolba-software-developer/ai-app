package com.bonsai.chat.speech

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The natural voice's memory contract (lazy load, 30 s idle unload, trim on
 * pressure, never free under a running synthesis) and the router's promise
 * that a broken natural voice degrades to the OS voice rather than silence.
 */
class NaturalVoiceTest {

    private class FakeBackend(var unavailable: String? = null) : PhononBackend {
        var loads = 0
        var closes = 0
        var failLoad: String? = null
        val spoken = mutableListOf<String>()
        var hold = false

        override fun unavailableReason(): String? = unavailable

        override suspend fun load(dir: String, lang: String): PhononVoice {
            failLoad?.let { error(it) }
            loads++
            return object : PhononVoice {
                override suspend fun speak(text: String) {
                    spoken += text
                    if (hold) awaitCancellation()
                }

                override fun stop() = Unit

                override suspend fun close() {
                    closes++
                }
            }
        }
    }

    private class OsTts : TtsEngine {
        private val _speaking = MutableStateFlow(false)
        override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()
        val spoken = mutableListOf<String>()
        override suspend fun speak(text: String) {
            spoken += text
        }

        override fun stop() = Unit
    }

    @Test
    fun nothingLoadsUntilTheFirstUtterance() = runTest {
        val backend = FakeBackend()
        val engine = PhononTtsEngine(backend, { "/voices" }, backgroundScope)
        runCurrent()
        assertEquals(0, backend.loads)
        assertFalse(engine.isLoaded.value)

        engine.speak("Hello.")
        assertEquals(1, backend.loads)
        assertTrue(engine.isLoaded.value)
    }

    @Test
    fun backToBackUtterancesReuseTheLoadedModel() = runTest {
        val backend = FakeBackend()
        val engine = PhononTtsEngine(backend, { "/voices" }, backgroundScope)
        engine.speak("One.")
        engine.speak("Two.")
        assertEquals(1, backend.loads)
        assertEquals(listOf("One.", "Two."), backend.spoken)
    }

    @Test
    fun unloadsAfterThirtySecondsIdle() = runTest {
        val backend = FakeBackend()
        val engine = PhononTtsEngine(backend, { "/voices" }, backgroundScope)
        engine.speak("Hello.")
        advanceTimeBy(29_000)
        runCurrent()
        assertTrue(engine.isLoaded.value, "still warm inside the idle window")
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(engine.isLoaded.value)
        assertEquals(1, backend.closes)
    }

    @Test
    fun speakingAgainRestartsTheIdleClock() = runTest {
        val backend = FakeBackend()
        val engine = PhononTtsEngine(backend, { "/voices" }, backgroundScope)
        engine.speak("One.")
        advanceTimeBy(20_000)
        engine.speak("Two.")
        advanceTimeBy(20_000)
        runCurrent()
        assertTrue(engine.isLoaded.value)
        assertEquals(0, backend.closes)
    }

    @Test
    fun trimMemoryWaitsForARunningUtteranceBeforeFreeing() = runTest {
        val backend = FakeBackend().apply { hold = true }
        val engine = PhononTtsEngine(backend, { "/voices" }, backgroundScope)
        val job = launch { engine.speak("Long reply.") }
        runCurrent()
        engine.trimMemory()
        runCurrent()
        // the native model must never be freed under ptts_speak
        assertEquals(0, backend.closes)
        job.cancel()
        runCurrent()
        assertEquals(1, backend.closes)
        assertFalse(engine.isLoaded.value)
    }

    @Test
    fun unavailableRuntimeRaisesSpeechUnavailable() = runTest {
        val backend = FakeBackend(unavailable = "not in this build")
        val engine = PhononTtsEngine(backend, { "/voices" }, backgroundScope)
        val error = runCatching { engine.speak("Hi.") }.exceptionOrNull()
        assertTrue(error is SpeechUnavailableException)
        assertEquals(0, backend.loads)
    }

    @Test
    fun routerUsesTheOsVoiceUnlessNaturalIsChosen() = runTest {
        val os = OsTts()
        val backend = FakeBackend()
        val router = VoiceRouter(os, PhononTtsEngine(backend, { "/v" }, backgroundScope), useNatural = { false })
        router.speak("Plain.")
        assertEquals(listOf("Plain."), os.spoken)
        assertEquals(0, backend.loads)
    }

    @Test
    fun routerSpeaksNaturallyWhenChosenAndReady() = runTest {
        val os = OsTts()
        val backend = FakeBackend()
        val router = VoiceRouter(os, PhononTtsEngine(backend, { "/v" }, backgroundScope), useNatural = { true })
        router.speak("Natural.")
        assertEquals(listOf("Natural."), backend.spoken)
        assertEquals(emptyList(), os.spoken)
    }

    @Test
    fun brokenNaturalVoiceFallsBackToTheOsVoiceAndSaysSo() = runTest {
        val os = OsTts()
        val backend = FakeBackend().apply { failLoad = "bad checkpoint" }
        var notice: String? = null
        val router = VoiceRouter(
            os,
            PhononTtsEngine(backend, { "/v" }, backgroundScope),
            useNatural = { true },
            onFallback = { notice = it },
        )
        router.speak("Still heard.")
        assertEquals(listOf("Still heard."), os.spoken)
        assertTrue(notice!!.contains("bad checkpoint"))
    }
}
