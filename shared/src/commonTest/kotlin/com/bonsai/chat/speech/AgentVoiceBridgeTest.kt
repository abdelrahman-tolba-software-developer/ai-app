package com.bonsai.chat.speech

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.grants.Authorization
import com.bonsai.chat.agent.grants.ConfirmationController
import com.bonsai.chat.agent.grants.GrantLanguage
import com.bonsai.chat.agent.grants.GrantMode
import com.bonsai.chat.agent.grants.GrantPhrases
import com.bonsai.chat.agent.grants.GrantSource
import com.bonsai.chat.agent.grants.GrantStore
import com.bonsai.chat.agent.grants.PendingConfirmation
import com.bonsai.chat.agent.grants.ResolvedField
import com.bonsai.chat.agent.grants.StepAuthorizer
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.voice.VoiceApprovalResolver
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The voice side of a pending confirmation (ticket 30), driven end to end
 * against the real [StepAuthorizer] and [GrantStore] so a spoken word is proved
 * to create — or refuse — a Grant exactly as a tap does.
 *
 * The properties this file exists to protect:
 *  - a spoken approval reaches [ConfirmationController.decide] and creates the
 *    Grant, in English **and** Arabic;
 *  - a spoken denial abandons the step and records nothing;
 *  - the hands-free loop can answer a card by voice: the bridge speaks the card
 *    and opens the mic for one answer;
 *  - an unmatched phrase decides nothing — a null is never a default yes;
 *  - **with the gate off, nothing is spoken and nothing resolves**, so no agent
 *    voice path is reachable;
 *  - speaking obeys the existing `autoSpeak` setting and the voice overlay, and
 *    a typed turn that merely auto-speaks never turns into a hot mic.
 *
 * Plan reports are not spoken here on purpose: they already reach the voice loop
 * through `onTurnFinished`, and the bridge does not re-speak them.
 */
class AgentVoiceBridgeTest {

    private class Tts : TtsEngine {
        private val _speaking = MutableStateFlow(false)
        override val isSpeaking: StateFlow<Boolean> = _speaking.asStateFlow()
        val spoken = mutableListOf<String>()
        var stopCount = 0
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
            stopCount++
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

    private class Harness(
        val tts: Tts,
        val stt: Stt,
        val speech: SpeechController,
        val controller: ConfirmationController,
        val store: GrantStore,
        val authorizer: StepAuthorizer,
        val bridge: AgentVoiceBridge,
    )

    private fun TestScope.harness(
        engaged: Boolean,
        agentEnabled: Boolean = true,
        vararg sessions: List<SttEvent>,
    ): Harness {
        val tts = Tts()
        val stt = Stt(*sessions)
        val speech = SpeechController(tts, stt, backgroundScope)
        val controller = ConfirmationController()
        val store = GrantStore(FakeFileSystem(), ROOT) { NOW }
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val authorizer = StepAuthorizer(store, controller, gate) { NOW }
        val bridge = AgentVoiceBridge(
            speech = speech,
            confirmations = controller,
            gate = gate,
            resolver = VoiceApprovalResolver(),
            voiceEngaged = { engaged },
            scope = backgroundScope,
        )
        return Harness(tts, stt, speech, controller, store, authorizer, bridge)
    }

    private fun dialTool(): FakeTool = FakeTool(
        name = "phone.dial",
        confirmation = ConfirmationPolicy.ALWAYS,
        args = listOf(FakeTool.arg("number")),
    )

    private fun args(): JsonObject = JsonObject(mapOf("number" to JsonPrimitive("+201001234567")))

    // ---- a spoken approval creates the Grant ------------------------------

    @Test
    fun aSpokenArabicApprovalReachesTheControllerAndCreatesTheGrant() = runTest {
        val h = harness(engaged = false)
        h.bridge.start()

        val pending = async { h.authorizer.authorize(dialTool(), args(), GrantLanguage.ARABIC) }
        h.controller.pending.first { it != null }

        // The model is never consulted: a table lookup decides, in Arabic.
        assertTrue(h.bridge.tryResolveSpoken("نعم"), "a listed Arabic approval word resolves")

        val authorization = assertIs<Authorization.ProceedConsumeOnce>(pending.await())
        val grant = h.store.find(authorization.grantId)
        assertNotNull(grant, "the spoken approval recorded a Grant")
        assertEquals(GrantMode.ONCE, grant.mode)
        assertEquals(GrantSource.USER_TURN, grant.source, "created only by an explicit user action")
        assertNull(h.controller.pending.value, "the card is cleared once answered")
    }

    @Test
    fun aSpokenEnglishAlwaysApprovalCreatesAStandingGrant() = runTest {
        val h = harness(engaged = false)
        h.bridge.start()

        val pending = async { h.authorizer.authorize(dialTool(), args(), GrantLanguage.ENGLISH) }
        h.controller.pending.first { it != null }

        assertTrue(h.bridge.tryResolveSpoken("always"))

        assertEquals(Authorization.Proceed, pending.await(), "a standing Grant consumes nothing at settle")
        val grant = h.store.standing(NOW).single()
        assertEquals(GrantMode.STANDING, grant.mode)
        assertEquals(GrantSource.USER_TURN, grant.source)
    }

    // ---- a spoken denial abandons the step --------------------------------

    @Test
    fun aSpokenDenialAbandonsTheStepAndRecordsNothing() = runTest {
        val h = harness(engaged = false)
        h.bridge.start()

        val pending = async { h.authorizer.authorize(dialTool(), args(), GrantLanguage.ENGLISH) }
        h.controller.pending.first { it != null }

        assertTrue(h.bridge.tryResolveSpoken("no"))

        val denied = assertIs<Authorization.Denied>(pending.await())
        assertEquals(GrantLanguage.ENGLISH, denied.language)
        assertTrue(h.store.all().isEmpty(), "Deny writes nothing — a Grant is only an explicit approval")
    }

    // ---- the hands-free loop answers a card by voice ----------------------

    @Test
    fun theBridgeSpeaksTheCardThenOpensTheMicAndASpokenYesDecidesIt() = runTest {
        val h = harness(engaged = true, sessions = arrayOf(listOf(SttEvent.Final("yes"))))
        h.bridge.start()

        val pending = async { h.authorizer.authorize(dialTool(), args(), GrantLanguage.ENGLISH) }
        runCurrent()

        val authorization = assertIs<Authorization.ProceedConsumeOnce>(pending.await())
        assertNotNull(h.store.find(authorization.grantId), "the voice-loop answer created the Grant")
        assertTrue(h.tts.spoken.isNotEmpty(), "the card was spoken before the mic opened")
        assertEquals(1, h.stt.opens, "the bridge opened the mic exactly once for the answer")
    }

    @Test
    fun anUnmatchedPhraseDecidesNothingAndSaysTheWordsThatAnswer() = runTest {
        val h = harness(engaged = true, sessions = arrayOf(listOf(SttEvent.Final("maybe later"))))
        h.bridge.start()

        val pending = async { h.authorizer.authorize(dialTool(), args(), GrantLanguage.ENGLISH) }
        h.controller.pending.first { it != null }
        runCurrent()
        runCurrent()
        runCurrent()

        // Nothing was decided: the card is still up and no Grant exists.
        assertNotNull(h.controller.pending.value, "an unmatched phrase leaves the card pending")
        assertTrue(h.store.all().isEmpty(), "an unmatched phrase is never a default yes")
        assertNotNull(h.speech.notice.value, "the user is told the words that do answer")

        // Clean up the still-suspended turn.
        h.controller.decide(com.bonsai.chat.agent.grants.ConfirmationDecision.DENY)
        assertIs<Authorization.Denied>(pending.await())
    }

    // ---- the gate ---------------------------------------------------------

    @Test
    fun withTheGateOffNothingIsSpokenAndNothingResolves() = runTest {
        val h = harness(engaged = true, agentEnabled = false)
        h.bridge.start()

        val waiting = async { h.controller.request("phone.dial", GrantLanguage.ENGLISH, emptyList()) }
        h.controller.pending.first { it != null }
        runCurrent()
        runCurrent()

        assertEquals(emptyList(), h.tts.spoken, "off means no agent card is ever voiced")
        assertEquals(0, h.stt.opens, "off means no approval mic is ever opened")
        assertTrue(!h.bridge.tryResolveSpoken("yes"), "off means a spoken phrase resolves nothing")

        h.controller.decide(com.bonsai.chat.agent.grants.ConfirmationDecision.DENY)
        waiting.await()
    }

    // ---- autoSpeak is respected, and never becomes a hot mic --------------

    @Test
    fun autoSpeakVoicesTheCardForATypedTurnWithoutOpeningTheMic() = runTest {
        val h = harness(engaged = false)
        h.speech.autoSpeak = true
        h.bridge.start()

        val waiting = async {
            h.controller.request(
                "phone.dial",
                GrantLanguage.ENGLISH,
                listOf(ResolvedField("Number", "+201001234567")),
            )
        }
        h.controller.pending.first { it != null }
        runCurrent()
        runCurrent()

        assertTrue(h.tts.spoken.isNotEmpty(), "autoSpeak voices the pending card")
        assertEquals(0, h.stt.opens, "a typed turn that auto-speaks never opens a surprise mic")

        h.controller.decide(com.bonsai.chat.agent.grants.ConfirmationDecision.DENY)
        waiting.await()
    }

    @Test
    fun withNeitherVoiceOverlayNorAutoSpeakNothingIsVoiced() = runTest {
        val h = harness(engaged = false)
        h.bridge.start()

        val waiting = async { h.controller.request("phone.dial", GrantLanguage.ENGLISH, emptyList()) }
        h.controller.pending.first { it != null }
        runCurrent()
        runCurrent()

        assertEquals(emptyList(), h.tts.spoken, "the existing silent behaviour is unchanged")

        h.controller.decide(com.bonsai.chat.agent.grants.ConfirmationDecision.DENY)
        waiting.await()
    }

    // ---- the spoken card is record-generated ------------------------------

    @Test
    fun theSpokenCardIsBuiltFromTheRecordGeneratedPhrases() = runTest {
        val h = harness(engaged = false)
        val pending = PendingConfirmation(
            toolName = "whatsapp.open_chat",
            language = GrantLanguage.ARABIC,
            fields = listOf(ResolvedField("المستلم", "سامي")),
        )

        val prompt = h.bridge.confirmationPrompt(pending)

        assertTrue(prompt.contains(GrantPhrases.cardHeading(GrantLanguage.ARABIC)), "uses the card heading")
        assertTrue(prompt.contains("سامي"), "carries the resolved field value, never a placeholder")
        assertTrue(prompt.contains("نعم"), "offers the table's own Arabic approval words")
        assertTrue(prompt.contains(GrantPhrases.deny(GrantLanguage.ARABIC)), "offers the deny label")
    }

    // ---- barge-in is preserved --------------------------------------------

    @Test
    fun speakingTheCardPreemptsPlaybackThroughTheSameBargeInController() = runTest {
        val h = harness(engaged = false)
        h.speech.autoSpeak = true
        h.tts.hold = true
        h.bridge.start()

        h.speech.speakNow("A long reply still playing.")
        runCurrent()
        assertTrue(h.tts.isSpeaking.value)
        val stopsBefore = h.tts.stopCount

        val waiting = async { h.controller.request("phone.dial", GrantLanguage.ENGLISH, emptyList()) }
        h.controller.pending.first { it != null }
        runCurrent()
        runCurrent()

        assertTrue(h.tts.stopCount > stopsBefore, "the card cuts the playing utterance, as barge-in requires")
        assertTrue(h.tts.spoken.any { it.contains(GrantPhrases.cardHeading(GrantLanguage.ENGLISH)) })

        h.controller.decide(com.bonsai.chat.agent.grants.ConfirmationDecision.DENY)
        waiting.await()
    }

    private companion object {
        const val ROOT = "/models"
        const val NOW = 1_700_000_000_000L
    }
}
