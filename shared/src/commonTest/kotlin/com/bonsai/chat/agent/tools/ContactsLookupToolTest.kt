package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.contacts.ContactPickCodec
import com.bonsai.chat.agent.platform.AbsentPlatformIntegrations
import com.bonsai.chat.agent.platform.ContactCandidate
import com.bonsai.chat.agent.platform.PlatformIntegrations
import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The contacts tool's declared properties and its honest outcomes.
 *
 * The properties the ticket cares about, asserted directly:
 *  - read-only by declaration, so `settle` answers COMPLETED and no Grant,
 *    confirmation card or receipt is anywhere on this path;
 *  - the permission is probed before every read and asked for, once, at first
 *    need — and a denial is PERMISSION_DENIED, never an empty list dressed up
 *    as "no such contact";
 *  - several matches are AMBIGUOUS with the numbered payload; the tool never
 *    picks;
 *  - no match is NO_MATCH; a provider that throws is PLATFORM_ERROR — failure
 *    is always a value.
 */
class ContactsLookupToolTest {

    private fun context(integrations: PlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = ContactsLookupTool.NAME,
        idempotencyKey = "adhoc:contacts.lookup",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(name: String) =
        Json.parseToJsonElement("""{"name":"$name"}""").jsonObject

    private fun granted(
        contacts: List<ContactCandidate> = emptyList(),
        requestGranted: Boolean = false,
    ) = FakePlatformIntegrations(
        contacts = contacts,
        grantedPermissions = setOf(PlatformPermission.CONTACTS),
        permissionRequestGranted = requestGranted,
    )

    private val sara = ContactCandidate("c1", "Sara Khan", listOf("+15550101"), "12 Palm St, Cairo")
    private val saraWork = ContactCandidate("c2", "Sara (work)")

    @Test
    fun theToolDeclaresItselfReadOnlyUnconfirmedAndSafeToRetry() {
        val tool = ContactsLookupTool()

        assertEquals("contacts.lookup", tool.name)
        assertEquals(SideEffect.NONE, tool.sideEffect, "a read has no side effect")
        assertEquals(ConfirmationPolicy.NEVER, tool.confirmation, "reading changes nothing")
        assertEquals(RetrySafety.IDEMPOTENT, tool.retrySafety)
        assertFalse(tool.verifiable, "settle never consults it for NONE: the read is its own evidence")
        assertTrue(tool.backgroundCapable, "nothing is displayed")
        assertEquals(listOf("name"), tool.args.map { it.name })
        assertTrue(tool.args.single().required)
        // The declared outcome the orchestrator derives from those properties:
        val settlement = com.bonsai.chat.agent.settle(
            tool,
            ToolResult(ok = true, payload = ContactPickCodec.resolvedPayload("Sara", sara), summary = "read"),
        )
        assertEquals(com.bonsai.chat.agent.StepOutcome.COMPLETED, settlement.outcome)
    }

    @Test
    fun aSingleMatchResolvesWithTheRecordItReadAndNothingMore() = runTest {
        val integrations = granted(contacts = listOf(sara))

        val result = ContactsLookupTool().execute(args("Sara"), context(integrations))

        assertTrue(result.ok)
        assertNull(result.failure)
        assertEquals(listOf("Sara"), integrations.contactQueries, "one literal read, exactly once")
        val resolved = ContactPickCodec.resolvedFrom(result.payload)
        assertEquals(sara, resolved, "the payload carries the whole record the read saw")
        assertEquals("Sara", ContactPickCodec.queryFrom(result.payload))
    }

    @Test
    fun severalMatchesAreAmbiguousWithTheNumberedListAndTheToolNeverPicks() = runTest {
        val integrations = granted(contacts = listOf(sara, saraWork))

        val result = ContactsLookupTool().execute(args("Sara"), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.AMBIGUOUS, result.failure)
        val pick = ContactPickCodec.pickListFrom(result.payload)
        assertEquals("Sara", pick?.query)
        assertEquals(
            listOf(1 to "Sara Khan", 2 to "Sara (work)"),
            pick?.options?.map { it.ordinal to it.displayName },
            "1-based, in provider order, language-neutral",
        )
    }

    @Test
    fun noMatchIsAnHonestNoMatchAndNeverAGuess() = runTest {
        val integrations = granted(contacts = emptyList())

        val result = ContactsLookupTool().execute(args("Sara"), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.NO_MATCH, result.failure)
        assertEquals("Sara", ContactPickCodec.queryFrom(result.payload))
    }

    @Test
    fun aMissingPermissionIsAskedOnceAtFirstNeedAndThenReads() = runTest {
        val integrations = FakePlatformIntegrations(
            contacts = listOf(sara),
            grantedPermissions = emptySet(),
            permissionRequestGranted = true,
        )

        val result = ContactsLookupTool().execute(args("Sara"), context(integrations))

        assertTrue(result.ok, "iOS suspends to the dialog result, so the same turn can read")
        assertEquals(listOf(PlatformPermission.CONTACTS), integrations.permissionRequests, "asked exactly once")
        assertEquals(listOf("Sara"), integrations.contactQueries)
    }

    @Test
    fun aDeniedPermissionIsPermissionDeniedAndNeverLooksLikeNoMatch() = runTest {
        val integrations = FakePlatformIntegrations(
            contacts = emptyList(),
            grantedPermissions = emptySet(),
            permissionRequestGranted = false,
        )

        val result = ContactsLookupTool().execute(args("Sara"), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
        assertTrue(integrations.contactQueries.isEmpty(), "nothing is read without the permission")
        assertEquals(listOf(PlatformPermission.CONTACTS), integrations.permissionRequests)
        assertEquals("Sara", ContactPickCodec.queryFrom(result.payload))
    }

    @Test
    fun aHeldPermissionIsNeverReAsked() = runTest {
        val integrations = granted(contacts = listOf(sara))

        ContactsLookupTool().execute(args("Sara"), context(integrations))

        assertTrue(integrations.permissionRequests.isEmpty(), "ADR 0005: ask at first need, never again")
        assertEquals(listOf(PlatformPermission.CONTACTS), integrations.permissionProbes)
    }

    @Test
    fun aBlankOrMissingNameIsAMissingArgumentBeforeAnyProbeOrRead() = runTest {
        val integrations = granted()

        val blank = ContactsLookupTool().execute(args("   "), context(integrations))
        val missing = ContactsLookupTool().execute(Json.parseToJsonElement("{}").jsonObject, context(integrations))

        assertEquals(FailureKind.MISSING_ARGUMENT, blank.failure)
        assertEquals(FailureKind.MISSING_ARGUMENT, missing.failure)
        assertTrue(integrations.permissionProbes.isEmpty())
        assertTrue(integrations.contactQueries.isEmpty())
    }

    @Test
    fun aProviderThatThrowsIsAValueNeverAnException() = runTest {
        val integrations = object : PlatformIntegrations by AbsentPlatformIntegrations {
            override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = true
            override suspend fun lookupContacts(query: String): List<ContactCandidate> =
                throw IllegalStateException("provider died")
        }

        val result = ContactsLookupTool().execute(args("Sara"), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        assertEquals("Sara", ContactPickCodec.queryFrom(result.payload))
    }
}
