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
 * The WhatsApp hand-off's declared properties and its truthful outcomes.
 *
 * The properties this file exists to protect:
 *  - it prepares and hands off only, so a successful result carries the number
 *    and message and never a send;
 *  - an attachment or a voice message is refused `UNSUPPORTED_CAPABILITY`, never
 *    silently dropped and never rerouted to another channel;
 *  - a missing WhatsApp installation fails `APP_NOT_INSTALLED` with no fallback;
 *  - a contact's name where a number belongs fails `MISSING_ARGUMENT` rather than
 *    reaching the hand-off and reporting a platform refusal;
 *  - no summary the tool can produce contains the word "sent".
 */
class WhatsAppOpenChatToolTest {

    private fun context(integrations: FakePlatformIntegrations) = ToolContext(
        planId = "adhoc",
        stepId = WhatsAppOpenChatTool.NAME,
        idempotencyKey = "adhoc:whatsapp.open_chat",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject

    private val installed = FakePlatformIntegrations(
        installedApps = setOf(TargetApp.WHATSAPP),
        whatsAppAccepted = true,
    )

    @Test
    fun theToolDeclaresItselfUnverifiableExternalForegroundOnlyAndGrantable() {
        val tool = WhatsAppOpenChatTool()

        assertEquals("whatsapp.open_chat", tool.name)
        assertEquals(SideEffect.EXTERNAL, tool.sideEffect)
        assertEquals(ConfirmationPolicy.GRANTABLE, tool.confirmation)
        assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety)
        assertFalse(tool.verifiable, "opening a chat says nothing about sending")
        assertFalse(tool.backgroundCapable, "it opens another application, so foreground-only")
        assertEquals(
            listOf("number", "message", "attachment", "voice_message"),
            tool.args.map { it.name },
        )
    }

    @Test
    fun aHandOffThePlatformAcceptedCarriesTheNumberAndMessageAndNothingMore() = runTest {
        val result = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"On my way"}"""),
            context(installed),
        )

        assertTrue(result.ok)
        assertEquals("+201001234567", result.payload["number"]?.jsonPrimitive?.content)
        assertEquals("On my way", result.payload["message"]?.jsonPrimitive?.content)
        assertEquals(
            listOf("+201001234567" to "On my way"),
            installed.whatsAppChats,
            "the chat is opened with the text ready, not sent",
        )
    }

    @Test
    fun anAttachmentIsRefusedAsUnsupportedAndNeverOpened() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.WHATSAPP),
            whatsAppAccepted = true,
        )

        val result = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"See this","attachment":"photo.jpg"}"""),
            context(integrations),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.UNSUPPORTED_CAPABILITY, result.failure)
        assertTrue(integrations.whatsAppChats.isEmpty(), "nothing is opened for a refused capability")
    }

    @Test
    fun aVoiceMessageIsRefusedAsUnsupportedAndNeverOpened() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.WHATSAPP),
            whatsAppAccepted = true,
        )

        val result = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"hi","voice_message":true}"""),
            context(integrations),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.UNSUPPORTED_CAPABILITY, result.failure)
        assertTrue(integrations.whatsAppChats.isEmpty())
    }

    @Test
    fun aMissingWhatsAppInstallationFailsWithNoFallbackChannel() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = emptySet())

        val result = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"On my way"}"""),
            context(integrations),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.APP_NOT_INSTALLED, result.failure)
        assertTrue(integrations.whatsAppChats.isEmpty())
    }

    @Test
    fun aRefusedHandOffSettlesFailedWithPlatformError() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.WHATSAPP),
            whatsAppAccepted = false,
        )

        val result = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"On my way"}"""),
            context(integrations),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
    }

    @Test
    fun aMissingNumberOrMessageIsRefusedBeforeAnythingIsOpened() = runTest {
        val integrations = FakePlatformIntegrations(installedApps = setOf(TargetApp.WHATSAPP))

        val noMessage = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"   "}"""),
            context(integrations),
        )
        val noNumber = WhatsAppOpenChatTool().execute(
            args("""{"number":"","message":"hi"}"""),
            context(integrations),
        )

        assertEquals(FailureKind.MISSING_ARGUMENT, noMessage.failure)
        assertEquals(FailureKind.MISSING_ARGUMENT, noNumber.failure)
        assertTrue(integrations.whatsAppChats.isEmpty())
    }

    @Test
    fun aNameInsteadOfANumberAsksForTheNumberRatherThanBlamingWhatsApp() = runTest {
        val result = WhatsAppOpenChatTool().execute(
            args("""{"number":"Sara","message":"On my way"}"""),
            context(installed),
        )

        assertFalse(result.ok)
        assertEquals(
            FailureKind.MISSING_ARGUMENT,
            result.failure,
            "the wa.me digit filter would have answered false and the step would have blamed the platform",
        )
        assertTrue(installed.whatsAppChats.isEmpty(), "no hand-off is attempted with an unresolved recipient")
    }

    @Test
    fun noSummaryTheToolCanProduceEverSaysSent() = runTest {
        val accepted = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"On my way"}"""),
            context(installed),
        )
        val refused = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"x","attachment":"a.png"}"""),
            context(installed),
        )
        val notInstalled = WhatsAppOpenChatTool().execute(
            args("""{"number":"+201001234567","message":"x"}"""),
            context(FakePlatformIntegrations(installedApps = emptySet())),
        )

        listOf(accepted.summary, refused.summary, notInstalled.summary).forEach { summary ->
            assertFalse(summary.contains("sent", ignoreCase = true), "summary says 'sent': $summary")
        }
    }
}
