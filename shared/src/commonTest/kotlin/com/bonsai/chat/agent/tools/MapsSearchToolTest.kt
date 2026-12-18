package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.TargetApp
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The Maps tool's declared properties and its three truthful outcomes.
 *
 * The tool never throws: an absent application, a refused hand-off and a blank
 * query are all values, because a sentence the user can be shown has to come
 * from somewhere.
 */
class MapsSearchToolTest {

    private fun context(integrations: FakePlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = MapsSearchTool.NAME,
        idempotencyKey = "adhoc:maps.search",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(query: String) = Json.parseToJsonElement("""{"query":"$query"}""").jsonObject

    @Test
    fun theToolDeclaresItselfUnverifiableExternalAndForegroundOnly() {
        val tool = MapsSearchTool()

        assertEquals("maps.search", tool.name)
        assertEquals(SideEffect.EXTERNAL, tool.sideEffect)
        assertEquals(ConfirmationPolicy.NEVER, tool.confirmation, "opening a search changes nothing")
        assertFalse(tool.verifiable, "nothing the user does inside Maps can be read back")
        assertFalse(tool.backgroundCapable, "it opens another application")
        assertEquals(listOf("query"), tool.args.map { it.name })
        assertTrue(tool.args.single().required)
    }

    @Test
    fun aHandOffThePlatformAcceptedReturnsTheQueryAndNothingMore() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsSearchAccepted = true,
        )

        val result = MapsSearchTool().execute(args("coffee shop near me"), context(integrations))

        assertTrue(result.ok)
        assertEquals("coffee shop near me", result.payload["query"]?.jsonPrimitive?.content)
        assertEquals(listOf("coffee shop near me"), integrations.mapsQueries)
        assertTrue(
            result.summary.contains("opened a maps search"),
            "the summary states the hand-off and nothing after it: ${result.summary}",
        )
    }

    @Test
    fun anAbsentMapsApplicationSettlesFailedWithAppNotInstalled() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = emptySet())

        val result = MapsSearchTool().execute(args("coffee"), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.APP_NOT_INSTALLED, result.failure)
        assertTrue(integrations.mapsQueries.isEmpty(), "the hand-off is never attempted")
    }

    @Test
    fun aRefusedHandOffSettlesFailedWithPlatformError() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsSearchAccepted = false,
        )

        val result = MapsSearchTool().execute(args("coffee"), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
    }

    @Test
    fun aBlankQueryIsRefusedBeforeAnythingIsProbedOrOpened() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = setOf(TargetApp.MAPS))

        val result = MapsSearchTool().execute(args("   "), context(integrations))

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.appProbes.isEmpty(), "nothing is probed for a query that cannot be used")
        assertTrue(integrations.mapsQueries.isEmpty())
    }

    @Test
    fun theCapabilityIsProbedBeforeTheHandOff() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsSearchAccepted = true,
        )

        MapsSearchTool().execute(args("coffee"), context(integrations))

        assertEquals(listOf(TargetApp.MAPS), integrations.appProbes)
    }

    @Test
    fun theQueryIsTrimmedBeforeItIsHandedOff() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.MAPS),
            mapsSearchAccepted = true,
        )

        MapsSearchTool().execute(args("  coffee  "), context(integrations))

        assertEquals(listOf("coffee"), integrations.mapsQueries)
    }
}
