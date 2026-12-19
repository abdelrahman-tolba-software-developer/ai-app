package com.bonsai.chat.agent

import com.bonsai.chat.agent.calendar.IsoDateTime
import com.bonsai.chat.agent.platform.ContactCandidate
import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.platform.TargetApp
import com.bonsai.chat.agent.protocol.ToolArgsResult
import com.bonsai.chat.agent.protocol.ToolArgsValidator
import com.bonsai.chat.agent.protocol.ToolCallParseResult
import com.bonsai.chat.agent.protocol.ToolCallParser
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.tools.AppOpenTool
import com.bonsai.chat.agent.tools.CalendarCreateTool
import com.bonsai.chat.agent.tools.ConfirmationPolicy
import com.bonsai.chat.agent.tools.ContactsLookupTool
import com.bonsai.chat.agent.tools.EmailComposeTool
import com.bonsai.chat.agent.tools.SmsComposeTool
import com.bonsai.chat.agent.tools.ToolContext
import com.bonsai.chat.agent.tools.ToolRegistry
import com.bonsai.chat.agent.tools.ToolResult
import com.bonsai.chat.agent.tools.WhatsAppOpenChatTool
import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The cross-cutting rules of the pipeline, asserted end to end rather than per
 * class: a date is parsed by code and never by the model, the frame parser stays
 * strict across the wrappers real models emit, and a read really does feed the
 * next action inside one Agent Turn.
 *
 * Each test here guards an invariant that a per-class unit test cannot see,
 * because it spans the validator, the loop, the dispatch, and the sentence the
 * user ends up with.
 */
class AgentPipelineRegressionTest {

    @Test
    fun datesAreParsedWithoutModelArithmetic() {
        assertEquals(0L, IsoDateTime.parseToEpochMs("1970-01-01T00:00:00Z", 0))
        assertEquals(0L, IsoDateTime.parseToEpochMs("1970-01-01T02:00:00+02:00", 0))
        assertNull(IsoDateTime.parseToEpochMs("2026-02-29T12:00", 0), "no invented leap day")
        assertNull(IsoDateTime.parseToEpochMs("2026-12-19T25:00", 0), "no invented hour")
        assertTrue(IsoDateTime.formatEpochStamp(0L, 0).contains("Thursday"))

        val args = Json.parseToJsonElement(
            """{"title":"Meeting","start_epoch_ms":"1970-01-01T00:00Z","end_epoch_ms":"1970-01-01T01:00Z"}""",
        ).jsonObject
        val normalized = assertIs<ToolArgsResult.Ok>(ToolArgsValidator.validate(CalendarCreateTool(), args))

        assertEquals(0L, normalized.args["start_epoch_ms"]?.jsonPrimitive?.longOrNull)
    }

    @Test
    fun alternateFramesStillRequireOneValidCall() {
        val call = """{"name":"app.open","args":{"app":"whatsapp"}}"""

        assertIs<ToolCallParseResult.Parsed>(ToolCallParser.parse(call))
        assertIs<ToolCallParseResult.Parsed>(ToolCallParser.parse("<tool_call>$call</tool_call>"))
        assertIs<ToolCallParseResult.ProtocolError>(
            ToolCallParser.parse("$call $call"),
            "two top-level objects are rejected, never partially honoured",
        )
        assertEquals(
            ToolCallParseResult.NoToolCall,
            ToolCallParser.parse("Here is an example: $call"),
            "a call quoted inside prose is not a call",
        )
    }

    @Test
    fun lookupResultFeedsNextActionWithoutSequencingWords() = runTest {
        val engine = FakeLlmEngine()
        engine.loadModel("fake", ModelConfig())
        engine.scriptToolCall("contacts.lookup", """{"name":"Sara"}""")
        engine.scriptToolCall("whatsapp.open_chat", """{"number":"+15550101","message":"Hello"}""")
        val platform = FakePlatformIntegrations(
            contacts = listOf(ContactCandidate("1", "Sara", listOf("+15550101"))),
            grantedPermissions = setOf(PlatformPermission.CONTACTS),
            installedApps = setOf(TargetApp.WHATSAPP),
            whatsAppAccepted = true,
        )
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(listOf(ContactsLookupTool(), WhatsAppOpenChatTool())),
            gate = AgentGate { AppSettings(agentEnabled = true) },
            integrations = platform,
            clock = FakeMonotonicClock(),
        )

        val result = assertIs<AgentTurnResult.Handled>(
            turn.run(listOf(EngineMessage(ChatRole.USER, "Message Sara on WhatsApp saying Hello"))),
        )

        assertEquals(2, engine.turns.size, "the read is followed by exactly one acting round")
        assertTrue(
            engine.turns[1].history.any { it.content.contains("TOOL RESULT") && it.content.contains("+15550101") },
            "the number reached the second round as tool result data",
        )
        assertEquals(listOf("+15550101" to "Hello"), platform.whatsAppChats)
        assertEquals(2, result.steps.size)
        assertFalse(result.answer.contains("sent"), result.answer)
    }

    @Test
    fun repeatReadDoesNotDispatchTwice() = runTest {
        val engine = FakeLlmEngine()
        engine.loadModel("fake", ModelConfig())
        repeat(2) { engine.scriptToolCall("contacts.lookup", """{"name":"Sara"}""") }
        val platform = FakePlatformIntegrations(
            contacts = listOf(ContactCandidate("1", "Sara")),
            grantedPermissions = setOf(PlatformPermission.CONTACTS),
        )
        val turn = AgentTurn(
            engine = engine,
            registry = ToolRegistry(listOf(ContactsLookupTool(), AppOpenTool())),
            gate = AgentGate { AppSettings(agentEnabled = true) },
            integrations = platform,
            clock = FakeMonotonicClock(),
        )

        turn.run(listOf(EngineMessage(ChatRole.USER, "Message Sara")))

        assertEquals(listOf("Sara"), platform.contactQueries, "a byte-identical call ends the loop")
    }

    @Test
    fun newToolsDispatchExactArguments() = runTest {
        val platform = FakePlatformIntegrations(handOffAccepted = true)
        val context = ToolContext("test", "step", "test:step", FakeMonotonicClock(), platform)
        fun args(text: String) = Json.parseToJsonElement(text).jsonObject

        assertTrue(AppOpenTool().execute(args("""{"app":"whatsapp"}"""), context).ok)
        assertTrue(
            SmsComposeTool().execute(args("""{"recipient":"+15550101","message":"Hello & مرحبًا"}"""), context).ok,
        )
        assertTrue(
            EmailComposeTool().execute(args("""{"to":"sara@example.com","subject":"Meet","body":"Hello"}"""), context).ok,
        )

        assertEquals(listOf("whatsapp"), platform.openedApps)
        assertEquals(listOf("+15550101" to "Hello & مرحبًا"), platform.smsDrafts)
        assertEquals(listOf(Triple("sara@example.com", "Meet", "Hello")), platform.emailDrafts)
    }

    @Test
    fun newHandoffsNeverClaimDelivery() {
        listOf(AppOpenTool(), SmsComposeTool(), EmailComposeTool()).forEach { tool ->
            assertEquals(ConfirmationPolicy.GRANTABLE, tool.confirmation)
            assertFalse(tool.backgroundCapable, "${tool.name} opens another application")
            assertEquals(
                StepOutcome.UNVERIFIABLE,
                settle(tool, ToolResult(true, JsonObject(emptyMap()), "opened")).outcome,
                "${tool.name} cannot be read back, so it cannot settle any other way",
            )
            assertFalse(
                stepSentence(tool.name, StepOutcome.UNVERIFIABLE, null).contains("sent"),
                "the sentence for ${tool.name} claims a delivery",
            )
        }
    }
}
