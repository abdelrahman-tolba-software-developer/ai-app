package com.bonsai.chat.agent

import com.bonsai.chat.agent.contacts.ContactPickList
import com.bonsai.chat.agent.platform.ContactCandidate
import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.ContactsLookupTool
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.chat.ToolStep
import com.bonsai.chat.chat.ToolStepStatus
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One Agent Turn over the contacts tool, asserted as behaviour over the fake
 * engine and the fake platform integrations — deliberately at the turn level,
 * not through the chat view model.
 *
 * The properties the ticket cares about:
 *  - a resolved lookup settles COMPLETED and says whose record it read, with
 *    a done chip rather than a failed one;
 *  - several matches park the numbered, language-neutral list with the pick
 *    hook and settle awaiting the user's pick;
 *  - no match and a denied permission each get their own honest sentence, and
 *    a denial never reads as "no such contact";
 *  - the sentence follows the language the user wrote in;
 *  - with the assistant off, nothing is probed, read or dispatched.
 */
class ContactsLookupTurnTest {

    private val sara = ContactCandidate("c1", "Sara Khan", listOf("+15550101"))
    private val saraMahmoud = ContactCandidate("c2", "Sara Mahmoud")

    private class Harness(
        val engine: FakeLlmEngine,
        val integrations: FakePlatformIntegrations,
        val turn: AgentTurn,
        val parked: MutableList<ContactPickList>,
    )

    private suspend fun harness(
        agentEnabled: Boolean = true,
        contacts: List<ContactCandidate> = listOf(sara),
        granted: Boolean = true,
        requestGranted: Boolean = false,
    ): Harness {
        val engine = FakeLlmEngine()
        engine.loadModel(MODEL_PATH, ModelConfig())
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val integrations = FakePlatformIntegrations(
            contacts = contacts,
            grantedPermissions = if (granted) setOf(PlatformPermission.CONTACTS) else emptySet(),
            permissionRequestGranted = requestGranted,
        )
        val parked = mutableListOf<ContactPickList>()
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(listOf(ContactsLookupTool())),
            gate = gate,
            integrations = integrations,
            clock = FakeMonotonicClock(),
            onContactPick = { parked += it },
        )
        return Harness(engine, integrations, turn, parked)
    }

    private fun history(text: String): List<EngineMessage> = listOf(EngineMessage(ChatRole.USER, text))

    private fun scriptLookup(name: String = "Sara") = """{"name":"$name"}"""

    // ---- resolved ----------------------------------------------------------

    @Test
    fun aSingleMatchSettlesCompletedAndNamesTheRecordItRead() = runTest {
        val h = harness(contacts = listOf(sara))
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find Sara in my contacts")))

        assertEquals("I found Sara Khan in your contacts.", handled.answer)
        assertNull(handled.awaiting, "a resolution waits for nobody")
        assertTrue(h.parked.isEmpty(), "nothing is parked")
        assertEquals(listOf("Sara"), h.integrations.contactQueries, "one literal read, exactly once")
        assertEquals(1, h.engine.turns.size, "no summarising turn after the read")

        val chip = handled.steps.single()
        assertEquals("agent:contacts.lookup", chip.id)
        assertEquals("Contact lookup", chip.label)
        assertEquals(ToolStepStatus.DONE, chip.status, "COMPLETED is a done chip, not a failed one")
        assertEquals("Read from your contacts; nothing was changed.", chip.detail)
    }

    // ---- ambiguous -----------------------------------------------------------

    @Test
    fun severalMatchesParkTheNumberedListAndSettleAwaitingThePick() = runTest {
        val h = harness(contacts = listOf(sara, saraMahmoud))
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find Sara in my contacts")))

        assertEquals(AwaitingReason.CONTACT_PICK, handled.awaiting)
        assertTrue(handled.answer.contains("1. Sara Khan"), handled.answer)
        assertTrue(handled.answer.contains("2. Sara Mahmoud"), handled.answer)
        assertTrue(handled.answer.contains("haven't picked one"), "the turn claims no choice")
        assertEquals(
            listOf(
                ContactPickList(
                    query = "Sara",
                    options = listOf(
                        com.bonsai.chat.agent.contacts.ContactPickOption(1, "c1", "Sara Khan"),
                        com.bonsai.chat.agent.contacts.ContactPickOption(2, "c2", "Sara Mahmoud"),
                    ),
                ),
            ),
            h.parked,
            "the language-neutral record goes to the hook, exactly once",
        )
        val chip = handled.steps.single()
        assertEquals(ToolStepStatus.FAILED, chip.status, "AMBIGUOUS did not settle the step")
        assertEquals("2 contacts matched; waiting for your pick.", chip.detail)
    }

    // ---- no match ------------------------------------------------------------

    @Test
    fun noMatchSaysNobodyWasFoundAndNamesTheQuery() = runTest {
        val h = harness(contacts = emptyList())
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find Sara in my contacts")))

        assertEquals("I couldn't find anyone called \"Sara\" in your contacts.", handled.answer)
        assertNull(handled.awaiting)
        assertTrue(h.parked.isEmpty())
        assertEquals(ToolStepStatus.FAILED, handled.steps.single().status)
        assertEquals("No contact matched that name.", handled.steps.single().detail)
    }

    // ---- permission ------------------------------------------------------------

    @Test
    fun aDeniedPermissionSaysThePermissionIsTheReasonAndReadsNothing() = runTest {
        val h = harness(granted = false, requestGranted = false)
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find Sara in my contacts")))

        assertEquals(
            "I don't have permission to read your contacts, so I looked nobody up. " +
                "You can change that in Settings.",
            handled.answer,
        )
        assertTrue(h.integrations.contactQueries.isEmpty(), "nothing is read without the permission")
        assertEquals(listOf(PlatformPermission.CONTACTS), h.integrations.permissionRequests, "asked once, at need")
        assertNull(handled.awaiting)
        val chip = handled.steps.single()
        assertEquals(ToolStepStatus.FAILED, chip.status)
        assertEquals("Contacts permission denied; nothing was read.", chip.detail)
    }

    @Test
    fun aPermissionGrantedOnRequestReadsInTheSameTurn() = runTest {
        // The iOS dialog suspends and answers inline, so the same turn reads.
        val h = harness(contacts = listOf(sara), granted = false, requestGranted = true)
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup())

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("find Sara in my contacts")))

        assertEquals("I found Sara Khan in your contacts.", handled.answer)
        assertEquals(listOf("Sara"), h.integrations.contactQueries)
    }

    // ---- language ---------------------------------------------------------------

    @Test
    fun aTurnWrittenInArabicIsAnsweredInArabic() = runTest {
        val h = harness(contacts = listOf(sara))
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup("سارة"))

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("ابحث عن سارة في جهات اتصالي")))

        assertEquals("وجدت Sara Khan في جهات اتصالك.", handled.answer)
        assertTrue(handled.steps.single().label.any { it in '\u0600'..'\u06FF' }, handled.steps.single().label)
    }

    @Test
    fun anArabicNoMatchIsAnsweredInArabic() = runTest {
        val h = harness(contacts = emptyList())
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup("سارة"))

        val handled = assertIs<AgentTurnResult.Handled>(h.turn.run(history("ابحث عن سارة")))

        assertEquals("لم أجد أحدًا باسم «سارة» في جهات اتصالك.", handled.answer)
    }

    // ---- the gate ------------------------------------------------------------------

    @Test
    fun anOffStateTurnProbesNothingReadsNothingAndDispatchesNothing() = runTest {
        val h = harness(agentEnabled = false)
        // Scripted and never consumed: the point is that it is never reached.
        h.engine.scriptToolCall(ContactsLookupTool.NAME, scriptLookup())

        assertEquals(AgentTurnResult.GateOff, h.turn.run(history("find Sara in my contacts")))

        assertTrue(h.engine.turns.isEmpty(), "no inference call while the assistant is off")
        assertTrue(h.integrations.contactQueries.isEmpty())
        assertTrue(h.integrations.permissionProbes.isEmpty())
        assertTrue(h.parked.isEmpty())
    }

    @Test
    fun theCatalogueCarriesTheContactsToolAsData() = runTest {
        val h = harness()
        h.engine.scriptText("no tool needed")

        h.turn.run(history("hello"))

        val system = h.engine.turns.single().systemPrompt.orEmpty()
        assertTrue(system.contains("contacts.lookup(name:string)"), system)
    }

    private companion object {
        const val MODEL_PATH = "/models/fake.gguf"
    }
}
