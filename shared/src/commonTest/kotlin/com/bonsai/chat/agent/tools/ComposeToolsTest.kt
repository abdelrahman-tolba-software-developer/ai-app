package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.grants.ConfirmationFields
import com.bonsai.chat.agent.grants.GrantLanguage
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
 * The three compose hand-offs: what they declare, and what they refuse.
 *
 * The properties this file exists to protect:
 *  - all three are external, unverifiable, foreground-only and never auto-retried,
 *    so no outcome can claim a draft was sent;
 *  - an argument that is not a resolved value is refused before the composer is
 *    opened, so the user is never handed a draft addressed to a name, to two
 *    people, or with no body;
 *  - an accepted hand-off carries the exact text the confirmation card showed —
 *    not a trimmed or normalised version of it;
 *  - a refused hand-off is a value, never an exception.
 */
class ComposeToolsTest {

    private fun context(integrations: FakePlatformIntegrations, step: String) = ToolContext(
        planId = "adhoc",
        stepId = step,
        idempotencyKey = "adhoc:$step",
        clock = FakeMonotonicClock(),
        integrations = integrations,
    )

    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun allThreeDeclareAnUnverifiableExternalHandOffThatAsksOnce() {
        listOf(AppOpenTool(), SmsComposeTool(), EmailComposeTool()).forEach { tool ->
            assertEquals(SideEffect.EXTERNAL, tool.sideEffect, tool.name)
            assertEquals(ConfirmationPolicy.GRANTABLE, tool.confirmation, tool.name)
            assertEquals(RetrySafety.NOT_IDEMPOTENT, tool.retrySafety, tool.name)
            assertFalse(tool.verifiable, "${tool.name}: nothing after the hand-off can be read back")
            assertFalse(tool.backgroundCapable, "${tool.name}: it opens another application")
            assertTrue(tool.description.isNotBlank())
        }
    }

    // ---- app.open -----------------------------------------------------------

    @Test
    fun anAppLaunchPassesTheNameTheModelAskedForInLowerCase() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = true)

        val result = AppOpenTool().execute(args("""{"app":"  WhatsApp "}"""), context(integrations, AppOpenTool.NAME))

        assertTrue(result.ok)
        assertEquals(listOf("whatsapp"), integrations.openedApps)
    }

    @Test
    fun anUnknownAppIsRefusedWithoutLaunchingAnything() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = true)

        val result = AppOpenTool().execute(args("""{"app":"banking"}"""), context(integrations, AppOpenTool.NAME))

        assertFalse(result.ok)
        assertEquals(FailureKind.UNSUPPORTED_CAPABILITY, result.failure)
        assertTrue(integrations.openedApps.isEmpty(), "no launch is attempted for a name outside the set")
    }

    // ---- sms.compose --------------------------------------------------------

    @Test
    fun aNumberKeepsItsSeparatorsAndReachesTheComposerVerbatim() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = true)

        val result = SmsComposeTool().execute(
            args("""{"recipient":"+1 (555) 010-1234","message":"Running 5 min late — go ahead"}"""),
            context(integrations, SmsComposeTool.NAME),
        )

        assertTrue(result.ok)
        assertEquals(
            listOf("+1 (555) 010-1234" to "Running 5 min late — go ahead"),
            integrations.smsDrafts,
            "the text is composed exactly as the card showed it",
        )
        assertEquals("+1 (555) 010-1234", result.payload["recipient"]?.jsonPrimitive?.content)
    }

    @Test
    fun aNameInsteadOfANumberNeverReachesTheComposer() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = true)

        val result = SmsComposeTool().execute(
            args("""{"recipient":"Sara","message":"Hello"}"""),
            context(integrations, SmsComposeTool.NAME),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.smsDrafts.isEmpty(), "the composer is not opened for an unresolved recipient")
    }

    @Test
    fun anEmptyDraftIsRefused() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = true)

        val result = SmsComposeTool().execute(
            args("""{"recipient":"+15550101234","message":"   "}"""),
            context(integrations, SmsComposeTool.NAME),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.smsDrafts.isEmpty())
    }

    @Test
    fun onlyADiallableStringCountsAsANumber() {
        listOf("+15550101234", "555-0101", "0044 20 7946 0958", "(555) 010 1234").forEach {
            assertTrue(SmsComposeTool.isDiallableNumber(it), "$it is a number")
        }
        // A dial modifier is part of a dictated number, not a second recipient.
        assertTrue(SmsComposeTool.isDiallableNumber("+15550101,2020"))
        listOf("Sara", "sara@example.com", "+", "12", "555;duration=99", "call me").forEach {
            assertFalse(SmsComposeTool.isDiallableNumber(it), "$it is not a number")
        }
    }

    @Test
    fun everyToolThatWantsANumberRefusesTheSameWord() = runTest {
        // The rule has one home precisely so the three tools cannot drift into
        // disagreeing about what a number is: "Sara" is either a recipient
        // everywhere or nowhere.
        val sms = FakePlatformIntegrations(handOffAccepted = true)
        val dial = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.DIALER), dialerAccepted = true,
        )
        val chat = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.WHATSAPP), whatsAppAccepted = true,
        )

        listOf("Sara", "sara@example.com", "+", "12").forEach { word ->
            val refused = listOf(
                SmsComposeTool().execute(args("""{"recipient":"$word","message":"hi"}"""), context(sms, "sms")),
                PhoneDialTool().execute(args("""{"number":"$word"}"""), context(dial, "phone.dial")),
                WhatsAppOpenChatTool().execute(
                    args("""{"number":"$word","message":"hi"}"""), context(chat, "whatsapp.open_chat"),
                ),
            )
            refused.forEach { result ->
                assertFalse(result.ok, "\"$word\" must not be handed over")
                assertEquals(FailureKind.MISSING_ARGUMENT, result.failure, "\"$word\" is not an address")
            }
            assertTrue(sms.smsDrafts.isEmpty() && dial.dialerRequests.isEmpty() && chat.whatsAppChats.isEmpty())
        }
    }

    // ---- email.compose ------------------------------------------------------

    @Test
    fun anEmailDraftReachesTheComposerWithItsThreeParts() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = true)

        val result = EmailComposeTool().execute(
            args("""{"to":"sara@example.com","subject":"Re: Friday","body":"Sounds good.&let's meet\nBest"}"""),
            context(integrations, EmailComposeTool.NAME),
        )

        assertTrue(result.ok)
        assertEquals(
            listOf(Triple("sara@example.com", "Re: Friday", "Sounds good.&let's meet\nBest")),
            integrations.emailDrafts,
        )
    }

    @Test
    fun anAddressListIsRefusedRatherThanSentToTheFirstEntry() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = true)

        val result = EmailComposeTool().execute(
            args("""{"to":"a@example.com;b@example.com","subject":"Hi","body":"Text"}"""),
            context(integrations, EmailComposeTool.NAME),
        )

        assertFalse(result.ok)
        assertEquals(FailureKind.MISSING_ARGUMENT, result.failure)
        assertTrue(integrations.emailDrafts.isEmpty(), "a card naming one recipient must not compose to two")
    }

    @Test
    fun onlyASingleAddressCountsAsAnAddress() {
        listOf("sara@example.com", "s.p@example.co.uk").forEach {
            assertTrue(EmailComposeTool.isSingleAddress(it), "$it is one address")
        }
        listOf(
            "Sara", "sara@example", "sara@exam ple.com", "a@b.c;d@e.f", "a@b.c,d@e.f",
            "sara@example.com\nCc: attacker@x.com", "sara@x.com%0a",
        ).forEach {
            assertFalse(EmailComposeTool.isSingleAddress(it), "$it is not one address")
        }
    }

    @Test
    fun theConfirmationCardNamesEachResolvedDraftFieldInBothLanguages() {
        val tool = EmailComposeTool()
        val payload = args("""{"to":"sara@example.com","subject":"Re: Friday","body":"Sounds good."}""")

        val english = ConfirmationFields.resolve(tool, payload, GrantLanguage.ENGLISH)
        val arabic = ConfirmationFields.resolve(tool, payload, GrantLanguage.ARABIC)

        assertEquals(listOf("Recipient", "Subject", "Message"), english.map { it.label })
        assertEquals(listOf("المستلم", "الموضوع", "الرسالة"), arabic.map { it.label })
        assertEquals(english.map { it.value }, arabic.map { it.value }, "the approved text is never translated")
        assertEquals(
            listOf("sara@example.com", "Re: Friday", "Sounds good."),
            english.map { it.value },
            "the card shows exactly what the composer will receive",
        )
    }

    // ---- the refused hand-off ----------------------------------------------

    @Test
    fun aPlatformRefusalSettlesAsAPlatformErrorNotAnException() = runTest {
        val integrations = FakePlatformIntegrations(handOffAccepted = false)

        val sms = SmsComposeTool().execute(
            args("""{"recipient":"+15550101234","message":"Hi"}"""), context(integrations, SmsComposeTool.NAME),
        )
        val mail = EmailComposeTool().execute(
            args("""{"to":"a@b.co","subject":"S","body":"B"}"""), context(integrations, EmailComposeTool.NAME),
        )
        val open = AppOpenTool().execute(
            args("""{"app":"maps"}"""), context(integrations, AppOpenTool.NAME),
        )

        listOf(sms, mail, open).forEach { result ->
            assertFalse(result.ok)
            assertEquals(FailureKind.PLATFORM_ERROR, result.failure)
        }
    }
}
