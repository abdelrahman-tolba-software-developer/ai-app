package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.platform.TargetApp
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The dial tool's declared properties and its truthful outcomes.
 *
 * The properties this file exists to protect:
 *  - the default path opens the dialler and places no call, needing no call
 *    permission;
 *  - direct placement checks the OS call permission and, when it is missing,
 *    fails `PERMISSION_DENIED` rather than placing anything;
 *  - an absent phone application, a refused hand-off, a blank number and a
 *    contact's name where a number belongs are all values, never exceptions;
 *  - the tool is foreground-only, unverifiable and never auto-retried.
 */
class PhoneDialToolTest {

    private fun context(integrations: FakePlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = PhoneDialTool.NAME,
        idempotencyKey = "adhoc:phone.dial",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun theToolDeclaresItselfUnverifiableExternalForegroundOnlyAndGrantable() {
        val tool = PhoneDialTool()

        assertEquals("phone.dial", tool.name)
        assertEquals(SideEffect.EXTERNAL, tool.sideEffect)
        assertEquals(ConfirmationPolicy.GRANTABLE, tool.confirmation, "it asks once and can be approved standing")
        assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety, "a call is never auto-retried")
        assertFalse(tool.verifiable, "no call state is ever read back")
        assertFalse(tool.backgroundCapable, "it opens another application, so foreground-only")
        assertEquals(listOf("number", "direct"), tool.args.map { it.name })
    }

    @Test
    fun theDefaultPathOpensTheDiallerAndPlacesNoCallNeedingNoPermission() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.DIALER),
            dialerAccepted = true,
        )

        val result = PhoneDialTool().execute(args("""{"number":"+201001234567"}"""), context(integrations))

        assertTrue(result.ok)
        assertEquals("+201001234567", result.payload["number"]?.jsonPrimitive?.content)
        assertEquals(false, result.payload["direct"]?.jsonPrimitive?.content?.toBoolean())
        // The hand-off asked the platform to open the dialler, not to place a call.
        assertEquals(listOf("+201001234567" to false), integrations.dialerRequests)
        // The default path never touches the call permission.
        assertTrue(
            PlatformPermission.CALL !in integrations.permissionProbes,
            "opening the dialler needs no call permission",
        )
    }

    @Test
    fun directPlacementWithoutTheCallPermissionFailsAndPlacesNothing() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.DIALER),
            dialerAccepted = true,
            grantedPermissions = emptySet(),
        )

        val result = PhoneDialTool().execute(
            args("""{"number":"+201001234567","direct":true}"""),
            context(integrations),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
        assertTrue(integrations.dialerRequests.isEmpty(), "no call is placed without the permission")
    }

    @Test
    fun directPlacementWithTheCallPermissionHandsOffWithPlaceCallTrue() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.DIALER),
            dialerAccepted = true,
            grantedPermissions = setOf(PlatformPermission.CALL),
        )

        val result = PhoneDialTool().execute(
            args("""{"number":"+201001234567","direct":true}"""),
            context(integrations),
        )

        assertTrue(result.ok)
        assertEquals(listOf("+201001234567" to true), integrations.dialerRequests)
    }

    @Test
    fun anAbsentPhoneApplicationSettlesFailedWithAppNotInstalled() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = emptySet())

        val result = PhoneDialTool().execute(args("""{"number":"+201001234567"}"""), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.APP_NOT_INSTALLED, result.failure)
        assertTrue(integrations.dialerRequests.isEmpty(), "the hand-off is never attempted")
    }

    @Test
    fun aRefusedHandOffSettlesFailedWithPlatformError() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.DIALER),
            dialerAccepted = false,
        )

        val result = PhoneDialTool().execute(args("""{"number":"+201001234567"}"""), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
    }

    @Test
    fun aNameInsteadOfANumberIsRefusedBeforeThePhoneApplicationIsProbed() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.DIALER),
            dialerAccepted = true,
        )

        val result = PhoneDialTool().execute(args("""{"number":"Sara"}"""), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure, "the turn should ask for the number")
        assertTrue(integrations.appProbes.isEmpty(), "a payload that cannot be dialled opens nothing")
        assertTrue(integrations.dialerRequests.isEmpty(), "and the dialler never sees a word")
    }

    @Test
    fun aBlankNumberIsRefusedBeforeAnythingIsProbedOrOpened() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = setOf(TargetApp.DIALER))

        val result = PhoneDialTool().execute(args("""{"number":"   "}"""), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.appProbes.isEmpty())
        assertTrue(integrations.dialerRequests.isEmpty())
    }

    @Test
    fun noSummaryForAnyOutcomeClaimsTheCallHappened() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.DIALER),
            dialerAccepted = true,
            grantedPermissions = setOf(PlatformPermission.CALL),
        )

        val defaultResult = PhoneDialTool().execute(args("""{"number":"+201001234567"}"""), context(integrations))
        val directResult = PhoneDialTool().execute(
            args("""{"number":"+201001234567","direct":true}"""),
            context(integrations),
        )

        listOf(defaultResult.summary, directResult.summary).forEach { summary ->
            listOf("placed the call", "call was placed", "called", "connected").forEach { claim ->
                assertFalse(summary.contains(claim, ignoreCase = true), "summary claims '$claim': $summary")
            }
        }
    }
}
