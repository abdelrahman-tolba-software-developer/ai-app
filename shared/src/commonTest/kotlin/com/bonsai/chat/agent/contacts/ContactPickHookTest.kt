package com.bonsai.chat.agent.contacts

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The contacts pick pre-turn hook, asserted through the gate it is registered
 * on — the same construction the memory forget hook's test uses.
 *
 * The sentences this file exists to prove are the ticket's: the pick is the
 * user's (deterministic, never a guess), the records are language-neutral (an
 * English-parked list is answerable in Arabic), a resolved pick does nothing
 * beyond being recorded on the seam a later dial tool consumes, a reply that
 * names nobody keeps the question parked, an ordinary turn expires it, and an
 * off-state turn resolves nothing.
 */
class ContactPickHookTest {

    private val list = ContactPickList(
        query = "Sara",
        options = listOf(
            ContactPickOption(1, "c1", "Sara Khan"),
            ContactPickOption(2, "c2", "Sara Mahmoud"),
        ),
    )

    private class Harness(agentEnabled: Boolean) {
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val notices = mutableListOf<String>()
        val hook = ContactPickHook(gate = gate, onNotice = { notices += it })
    }

    // ---- the gate ----------------------------------------------------------

    @Test
    fun anOffStateTurnResolvesNothingAndSaysNothing() = runTest {
        val h = Harness(agentEnabled = false)
        h.gate.registerPreTurnHook(h.hook)
        h.hook.park(list)

        h.gate.preTurn("2")

        assertEquals(list, h.hook.pending.value, "the parked question is untouched while off")
        assertNull(h.hook.resolved.value)
        assertTrue(h.notices.isEmpty())
    }

    @Test
    fun withNothingParkedThereIsNoQuestionToAnswer() = runTest {
        val h = Harness(agentEnabled = true)

        assertEquals(ContactPickOutcome.NothingParked, h.hook.resolve("2"))
        assertNull(h.hook.resolved.value)
    }

    // ---- resolution ---------------------------------------------------------

    @Test
    fun anOrdinalAnswerResolvesAndRecordsThePickOnTheSeam() = runTest {
        val h = Harness(agentEnabled = true)
        h.gate.registerPreTurnHook(h.hook)
        h.hook.park(list)

        h.gate.preTurn("2")

        assertNull(h.hook.pending.value, "the question is answered, so it is no longer parked")
        assertEquals(list.options[1], h.hook.resolved.value, "the seam a later dial tool consumes")
        assertEquals(
            listOf("That's Sara Mahmoud. I've noted who you mean — nothing has been done with it yet."),
            h.notices,
            "the notice claims nothing beyond noting the pick",
        )
    }

    @Test
    fun aListParkedInEnglishIsAnswerableInArabic() = runTest {
        val h = Harness(agentEnabled = true)
        h.gate.registerPreTurnHook(h.hook)
        h.hook.park(list)

        h.gate.preTurn("الأول")

        assertEquals(list.options[0], h.hook.resolved.value, "the records are language-neutral")
        val notice = h.notices.single()
        assertTrue(notice.any { it in '\u0600'..'\u06FF' }, "the notice follows the answer's language: $notice")
    }

    @Test
    fun aNameAnswerResolvesWithoutTheModelAndWithoutAGuess() = runTest {
        val h = Harness(agentEnabled = true)
        h.hook.park(list)

        val outcome = h.hook.resolve("Sara Mahmoud")

        assertIs<ContactPickOutcome.Resolved>(outcome)
        assertEquals("c2", outcome.option.contactId)
        assertEquals(ResponseLanguage.ENGLISH, outcome.language)
        assertEquals(list.options[1], h.hook.resolved.value)
    }

    @Test
    fun aReplyThatNamesNobodyKeepsTheQuestionParked() = runTest {
        val h = Harness(agentEnabled = true)
        h.gate.registerPreTurnHook(h.hook)
        h.hook.park(list)

        h.gate.preTurn("9")

        assertEquals(list, h.hook.pending.value, "an ordinal outside the list parks the question again")
        assertNull(h.hook.resolved.value, "nothing is chosen on the user's behalf")
        assertEquals(1, h.notices.size)
        assertTrue(h.notices.single().contains("doesn't name one of the contacts"), h.notices.single())
    }

    @Test
    fun anOrdinaryTurnExpiresTheParkAndSaysNothing() = runTest {
        val h = Harness(agentEnabled = true)
        h.gate.registerPreTurnHook(h.hook)
        h.hook.park(list)

        h.gate.preTurn("what's the weather like?")

        assertNull(h.hook.pending.value, "a lookup changed nothing, so dropping it destroys nothing")
        assertNull(h.hook.resolved.value)
        assertTrue(h.notices.isEmpty())
    }

    @Test
    fun parkingAgainClearsAnEarlierResolution() {
        val h = Harness(agentEnabled = true)
        h.hook.park(list)
        h.hook.resolve("1")
        assertEquals(list.options[0], h.hook.resolved.value)

        h.hook.park(list)

        assertNull(h.hook.resolved.value, "a new question supersedes an answered one")
        assertEquals(list, h.hook.pending.value)
    }

    @Test
    fun theOutcomeNoticeFunctionIsPureOverTheOutcomes() {
        val resolved = ContactPickOutcome.Resolved(list.options[0], ResponseLanguage.ARABIC)
        assertTrue(resolved.notice()?.contains("Sara Khan") == true)
        assertTrue(resolved.notice()?.any { it in '\u0600'..'\u06FF' } == true)
        assertNull(ContactPickOutcome.NothingParked.notice())
        assertNull(ContactPickOutcome.NotAnAnswer.notice())
        assertTrue(
            ContactPickOutcome.Unresolved(ResponseLanguage.ENGLISH).notice()
                ?.contains("Reply with one of the numbers") == true,
        )
    }
}
