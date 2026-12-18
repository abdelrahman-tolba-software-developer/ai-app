package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.tools.CalendarCreateTool
import com.bonsai.chat.agent.tools.CalendarDeleteTool
import com.bonsai.chat.agent.tools.CalendarUpdateTool
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The gate and confirmation guarantee for the three calendar **write** tools
 * (create, update, delete — tickets 14 and 15), asserted with the *real* tools
 * rather than fakes, in the same construction [ExternalHandOffGateTest] set for
 * the external hand-offs.
 *
 * The dispatch-time properties this file exists to protect:
 *  - **with the assistant off, nothing writes** — [StepAuthorizer] denies before
 *    it publishes a card or writes a Grant, for all three tools, in either
 *    language (ADR 0005's "off means no", ADR 0003's foreground-only side
 *    effect). A calendar write is an EXTERNAL side effect, so an off-gate — and
 *    therefore off-screen — dispatch must be meaningless, not merely disallowed;
 *  - with the assistant on and no standing Grant, each write is `GRANTABLE`, so
 *    it asks rather than silently running, and a Deny writes nothing;
 *  - all three declare themselves foreground-only and verifiable, which is what
 *    makes the read-back in the tools reachable at all.
 */
class CalendarWriteGateTest {

    private val tools: List<Tool> = listOf(CalendarCreateTool(), CalendarUpdateTool(), CalendarDeleteTool())

    @Test
    fun withTheAssistantOffNoneOfTheThreeWritesDispatchesACardOrWritesAGrant() = runTest {
        tools.forEach { tool ->
            val h = harness(agentEnabled = false)

            val authorization = h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH)

            val denied = assertIs<Authorization.Denied>(authorization, "${tool.name} must be denied when off")
            assertEquals(GrantLanguage.ENGLISH, denied.language)
            assertNull(h.controller.pending.value, "${tool.name}: off means no card is ever shown")
            assertTrue(h.store.all().isEmpty(), "${tool.name}: off means no Grant is ever created")
        }
    }

    @Test
    fun theOffGateDeniesInArabicToo() = runTest {
        tools.forEach { tool ->
            val h = harness(agentEnabled = false)

            val authorization = h.authorizer.authorize(tool, args(), GrantLanguage.ARABIC)

            val denied = assertIs<Authorization.Denied>(authorization)
            assertEquals(GrantLanguage.ARABIC, denied.language, "the denial reads in the user's language")
            assertNull(h.controller.pending.value)
            assertTrue(h.store.all().isEmpty())
        }
    }

    @Test
    fun withTheAssistantOnAndNoGrantEachWriteAsksRatherThanRunningSilently() = runTest {
        tools.forEach { tool ->
            val h = harness(agentEnabled = true)

            val pending = async { h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH) }
            val card = h.controller.pending.first { it != null }
            assertNotNull(card, "${tool.name}: a GRANTABLE write with no standing Grant shows the card")
            assertEquals(tool.name, card.toolName)
            h.controller.decide(ConfirmationDecision.DENY)

            assertIs<Authorization.Denied>(pending.await(), "${tool.name}: a denial abandons the step")
            assertTrue(h.store.all().isEmpty(), "${tool.name}: Deny writes nothing")
        }
    }

    @Test
    fun allThreeDeclareThemselvesGrantableForegroundOnlyAndVerifiable() {
        tools.forEach { tool ->
            assertEquals(
                ConfirmationPolicy.GRANTABLE,
                tool.confirmation,
                "${tool.name}: confirmation is required unless a grant covers it",
            )
            assertFalse(tool.backgroundCapable, "${tool.name}: a calendar write is foreground-only (ADR 0003)")
            assertTrue(tool.verifiable, "${tool.name}: every write is verified by a read-back")
        }
    }

    // ---- helpers ----------------------------------------------------------

    private class Harness(
        val store: GrantStore,
        val controller: ConfirmationController,
        val authorizer: StepAuthorizer,
    )

    private fun harness(agentEnabled: Boolean): Harness {
        val store = GrantStore(FakeFileSystem(), ROOT) { NOW }
        val controller = ConfirmationController()
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val authorizer = StepAuthorizer(store, controller, gate) { NOW }
        return Harness(store, controller, authorizer)
    }

    private fun args(): JsonObject = JsonObject(
        mapOf(
            "id" to JsonPrimitive("evt-1"),
            "title" to JsonPrimitive("Standup"),
            "start_epoch_ms" to JsonPrimitive(1_700_000_000_000L),
            "end_epoch_ms" to JsonPrimitive(1_700_000_900_000L),
        ),
    )

    private companion object {
        const val ROOT = "/models"
        const val NOW = 1_700_000_000_000L
    }
}
