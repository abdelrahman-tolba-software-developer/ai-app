package com.bonsai.chat.agent.tools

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
 * The navigation tool's declared properties and its truthful outcomes.
 *
 * The properties this file exists to protect:
 *  - navigation requires confirmation unless a grant covers it, which the
 *    `GRANTABLE` policy declares and the authorizer enforces — the tool never
 *    routes to an unconfirmed destination;
 *  - a missing maps application fails `APP_NOT_INSTALLED`;
 *  - a refused hand-off and a blank destination are values, never exceptions;
 *  - the tool is foreground-only, unverifiable and never auto-retried.
 */
class MapsNavigateToolTest {

    private fun context(integrations: FakePlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = MapsNavigateTool.NAME,
        idempotencyKey = "adhoc:maps.navigate",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun theToolDeclaresItselfUnverifiableExternalForegroundOnlyAndGrantable() {
        val tool = MapsNavigateTool()

        assertEquals("maps.navigate", tool.name)
        assertEquals(SideEffect.EXTERNAL, tool.sideEffect)
        assertEquals(
            ConfirmationPolicy.GRANTABLE,
            tool.confirmation,
            "navigation asks unless a matching standing grant exists",
        )
        assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety)
        assertFalse(tool.verifiable, "nothing after the hand-off can be read back")
        assertFalse(tool.backgroundCapable, "it opens another application, so foreground-only")
        assertEquals(listOf("destination"), tool.args.map { it.name })
        assertTrue(tool.args.single().required)
    }

    @Test
    fun aHandOffThePlatformAcceptedCarriesTheResolvedDestination() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsNavigationAccepted = true,
        )

        val result = MapsNavigateTool().execute(args("""{"destination":"12 Nile St, Cairo"}"""), context(integrations))

        assertTrue(result.ok)
        assertEquals("12 Nile St, Cairo", result.payload["destination"]?.jsonPrimitive?.content)
        assertEquals(listOf("12 Nile St, Cairo"), integrations.navigationDestinations)
    }

    @Test
    fun aMissingMapsApplicationSettlesFailedWithAppNotInstalled() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = emptySet())

        val result = MapsNavigateTool().execute(args("""{"destination":"home"}"""), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.APP_NOT_INSTALLED, result.failure)
        assertTrue(integrations.navigationDestinations.isEmpty(), "the hand-off is never attempted")
    }

    @Test
    fun aRefusedHandOffSettlesFailedWithPlatformError() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsNavigationAccepted = false,
        )

        val result = MapsNavigateTool().execute(args("""{"destination":"home"}"""), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
    }

    @Test
    fun aBlankDestinationIsRefusedBeforeAnythingIsProbedOrOpened() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = setOf(TargetApp.MAPS))

        val result = MapsNavigateTool().execute(args("""{"destination":"   "}"""), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.appProbes.isEmpty())
        assertTrue(integrations.navigationDestinations.isEmpty())
    }

    @Test
    fun theDestinationIsTrimmedBeforeItIsHandedOff() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsNavigationAccepted = true,
        )

        MapsNavigateTool().execute(args("""{"destination":"  home  "}"""), context(integrations))

        assertEquals(listOf("home"), integrations.navigationDestinations)
    }

    @Test
    fun theSuccessSummaryNeverClaimsNavigationStarted() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsNavigationAccepted = true,
        )

        val result = MapsNavigateTool().execute(args("""{"destination":"home"}"""), context(integrations))

        listOf("started navigation", "began navigating", "navigating to").forEach { claim ->
            assertFalse(result.summary.contains(claim, ignoreCase = true), "summary claims '$claim': ${result.summary}")
        }
    }
}
