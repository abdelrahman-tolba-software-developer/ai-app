package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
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
 * The dispatch-time decision point, asserted as behaviour (ADR 0005).
 *
 * The properties this file exists to protect:
 *  - a `NEVER` tool runs without a card and without a Grant;
 *  - an `ALWAYS`/`GRANTABLE` tool with no live standing Grant shows the card,
 *    and only the user's tap creates a Grant;
 *  - **Approve once** makes a `ONCE` Grant that [StepAuthorizer.settle] spends,
 *    so the same approval cannot authorise a second action;
 *  - **Approve always** makes a `STANDING` Grant that expires in 30 days and
 *    covers the tool from now on;
 *  - **Deny** records nothing;
 *  - a live standing Grant suppresses the card, but a revoked one does not;
 *  - **with the gate off, no card is published and no Grant is created.**
 */
class StepAuthorizerTest {

    // ---- never-ask tools --------------------------------------------------

    @Test
    fun aNeverToolProceedsWithoutACardAndWithoutAGrant() = runTest {
        val h = harness()
        val tool = FakeTool(name = "maps.search", confirmation = ConfirmationPolicy.NEVER)

        val authorization = h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH)

        assertEquals(Authorization.Proceed, authorization)
        assertNull(h.controller.pending.value, "a NEVER tool never publishes a card")
        assertTrue(h.store.all().isEmpty(), "and never records a Grant")
    }

    // ---- the gate is never bypassed ---------------------------------------

    @Test
    fun anOffGateDeniesBeforeAnyCardIsPublishedOrAnyGrantIsWritten() = runTest {
        val h = harness(agentEnabled = false)
        val tool = FakeTool(name = "phone.dial", confirmation = ConfirmationPolicy.ALWAYS)

        val authorization = h.authorizer.authorize(tool, args(), GrantLanguage.ARABIC)

        val denied = assertIs<Authorization.Denied>(authorization)
        assertEquals(GrantLanguage.ARABIC, denied.language, "the denial reads in the user's language")
        assertNull(h.controller.pending.value, "off means no card is ever shown")
        assertTrue(h.store.all().isEmpty(), "off means no Grant is ever created")
    }

    // ---- approve once -----------------------------------------------------

    @Test
    fun approveOnceCreatesAOnceGrantAndSettleSpendsIt() = runTest {
        val h = harness()
        val tool = dialTool(ConfirmationPolicy.ALWAYS)

        val pending = async { h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH) }
        val card = h.controller.pending.first { it != null }!!
        assertEquals("phone.dial", card.toolName)
        h.controller.decide(ConfirmationDecision.APPROVE_ONCE)
        val authorization = assertIs<Authorization.ProceedConsumeOnce>(pending.await())

        val grant = h.store.find(authorization.grantId)
        assertNotNull(grant, "the approval recorded a Grant")
        assertEquals(GrantMode.ONCE, grant.mode, "Approve once makes a once Grant")
        assertEquals(GrantSource.USER_TURN, grant.source, "created only by the user's tap")
        assertNull(grant.expiresAtMs, "a once Grant is bounded by its step, not by time")
        assertTrue(grant.isActive(NOW), "it is live before the step settles")

        h.authorizer.settle(authorization)
        val spent = h.store.find(authorization.grantId)!!
        assertEquals(NOW, spent.consumedAtMs, "settle spends the once Grant")
        assertTrue(!spent.isActive(NOW), "a spent Grant is no longer held")
    }

    @Test
    fun aOnceGrantCannotAuthoriseASecondInvocation() = runTest {
        val h = harness()
        val tool = dialTool(ConfirmationPolicy.ALWAYS)

        // First invocation: approve once, settle.
        val first = async { h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH) }
        h.controller.pending.first { it != null }
        h.controller.decide(ConfirmationDecision.APPROVE_ONCE)
        val firstAuth = assertIs<Authorization.ProceedConsumeOnce>(first.await())
        h.authorizer.settle(firstAuth)

        // Second invocation: the spent once Grant covers nothing, so the card returns.
        val second = async { h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH) }
        val card = h.controller.pending.first { it != null }
        assertNotNull(card, "a once Grant is never reusable — the user is asked again")
        h.controller.decide(ConfirmationDecision.DENY)
        assertIs<Authorization.Denied>(second.await())
    }

    // ---- approve always ---------------------------------------------------

    @Test
    fun approveAlwaysCreatesAThirtyDayStandingGrantThatCoversTheNextCall() = runTest {
        val h = harness()
        val tool = dialTool(ConfirmationPolicy.GRANTABLE)

        val pending = async { h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH) }
        h.controller.pending.first { it != null }
        h.controller.decide(ConfirmationDecision.APPROVE_ALWAYS)
        val authorization = pending.await()

        assertEquals(Authorization.Proceed, authorization, "a standing Grant consumes nothing at settle")
        val grant = h.store.standing(NOW).single()
        assertEquals(GrantMode.STANDING, grant.mode)
        assertEquals(GrantSource.USER_TURN, grant.source)
        assertEquals(NOW + Grant.STANDING_DEFAULT_TTL_MS, grant.expiresAtMs, "30 days by default")

        // The next invocation of the same tool is covered without a card.
        val again = h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH)
        assertEquals(Authorization.Proceed, again)
        assertNull(h.controller.pending.value, "a live standing Grant suppresses the card")
    }

    // ---- deny -------------------------------------------------------------

    @Test
    fun denyAbandonsTheStepAndRecordsNoGrant() = runTest {
        val h = harness()
        val tool = dialTool(ConfirmationPolicy.ALWAYS)

        val pending = async { h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH) }
        h.controller.pending.first { it != null }
        h.controller.decide(ConfirmationDecision.DENY)
        val authorization = pending.await()

        assertIs<Authorization.Denied>(authorization)
        assertTrue(h.store.all().isEmpty(), "Deny writes nothing — a Grant is only an explicit approval")
    }

    // ---- revocation takes effect immediately ------------------------------

    @Test
    fun aRevokedStandingGrantStopsCoveringAndTheUserIsAskedAgain() = runTest {
        val h = harness()
        val tool = dialTool(ConfirmationPolicy.ALWAYS)
        h.store.create("phone.dial", null, GrantMode.STANDING, GrantSource.USER_TURN, now = NOW)

        assertEquals(
            Authorization.Proceed,
            h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH),
            "covered while the standing Grant is live",
        )
        assertNull(h.controller.pending.value)

        h.store.revoke(h.store.coveringStanding("phone.dial", null, NOW)!!.id, NOW)

        val again = async { h.authorizer.authorize(tool, args(), GrantLanguage.ENGLISH) }
        assertNotNull(h.controller.pending.first { it != null }, "revocation is immediate: the card returns")
        h.controller.decide(ConfirmationDecision.DENY)
        assertIs<Authorization.Denied>(again.await())
    }

    // ---- helpers ----------------------------------------------------------

    private class Harness(
        val store: GrantStore,
        val controller: ConfirmationController,
        val authorizer: StepAuthorizer,
    )

    private fun harness(agentEnabled: Boolean = true): Harness {
        val store = GrantStore(FakeFileSystem(), ROOT) { NOW }
        val controller = ConfirmationController()
        val gate = AgentGate { AppSettings(agentEnabled = agentEnabled) }
        val authorizer = StepAuthorizer(store, controller, gate) { NOW }
        return Harness(store, controller, authorizer)
    }

    private fun dialTool(confirmation: ConfirmationPolicy): FakeTool = FakeTool(
        name = "phone.dial",
        confirmation = confirmation,
        args = listOf(FakeTool.arg("number")),
    )

    private fun args(): JsonObject = JsonObject(mapOf("number" to JsonPrimitive("+201001234567")))

    private companion object {
        const val ROOT = "/models"
        const val NOW = 1_700_000_000_000L
    }
}
