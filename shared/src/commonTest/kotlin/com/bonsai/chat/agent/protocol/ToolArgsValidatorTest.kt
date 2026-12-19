package com.bonsai.chat.agent.protocol

import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ArgType
import com.bonsai.chat.agent.tools.MapsSearchTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Argument validation against the shape a tool declared: the model never
 * supplies a value the tool did not declare, and a payload that does not
 * validate is never dispatched.
 *
 * The epoch-argument tests pin the second half of that contract: an argument
 * named `*_epoch_ms` accepts the ISO-8601 text a small model can write, and the
 * rule is keyed off the declared argument name — not off which tool declared it.
 */
class ToolArgsValidatorTest {

    private fun args(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun declaredArgumentsOfTheRightTypeAreAccepted() {
        val tool = MapsSearchTool()

        val result = ToolArgsValidator.validate(tool, args("""{"query":"coffee shop"}"""))

        val ok = assertIs<ToolArgsResult.Ok>(result)
        assertEquals(1, ok.args.size)
        assertTrue(ok.droppedKeys.isEmpty())
    }

    @Test
    fun anUndeclaredKeyIsDroppedAndRecordedRatherThanPassedThrough() {
        val tool = MapsSearchTool()

        val result = ToolArgsValidator.validate(tool, args("""{"query":"coffee","to":"123"}"""))

        val ok = assertIs<ToolArgsResult.Ok>(result)
        assertEquals(listOf("to"), ok.droppedKeys, "the drop is recorded, never silent")
        assertTrue("to" !in ok.args, "and the tool is never handed a value it did not declare")
    }

    @Test
    fun aMissingRequiredArgumentIsInvalid() {
        val result = ToolArgsValidator.validate(MapsSearchTool(), args("{}"))

        val invalid = assertIs<ToolArgsResult.Invalid>(result)
        assertEquals("query", invalid.key)
        assertEquals(ArgType.STRING, invalid.expected)
    }

    @Test
    fun aMistypedArgumentIsInvalid() {
        val result = ToolArgsValidator.validate(MapsSearchTool(), args("""{"query":42}"""))

        assertIs<ToolArgsResult.Invalid>(result)
    }

    @Test
    fun anOptionalArgumentMayBeAbsent() {
        val tool = FakeTool(
            name = "fake.tool",
            args = listOf(FakeTool.arg("required_one"), FakeTool.arg("optional_one", required = false)),
        )

        val result = ToolArgsValidator.validate(tool, args("""{"required_one":"x"}"""))

        val ok = assertIs<ToolArgsResult.Ok>(result)
        assertEquals(1, ok.args.size)
    }

    @Test
    fun everyDeclaredTypeIsChecked() {
        val tool = FakeTool(
            name = "fake.tool",
            args = listOf(
                FakeTool.arg("text", ArgType.STRING),
                FakeTool.arg("count", ArgType.NUMBER),
                FakeTool.arg("flag", ArgType.BOOLEAN),
                FakeTool.arg("items", ArgType.STRING_LIST),
            ),
        )

        val good = ToolArgsValidator.validate(
            tool,
            args("""{"text":"x","count":3,"flag":true,"items":["a","b"]}"""),
        )
        assertIs<ToolArgsResult.Ok>(good)

        listOf(
            """{"text":1,"count":3,"flag":true,"items":["a"]}""",
            """{"text":"x","count":"3","flag":true,"items":["a"]}""",
            """{"text":"x","count":3,"flag":"true","items":["a"]}""",
            """{"text":"x","count":3,"flag":true,"items":[1]}""",
            """{"text":"x","count":3,"flag":true,"items":"a"}""",
        ).forEach { payload ->
            assertIs<ToolArgsResult.Invalid>(
                ToolArgsValidator.validate(tool, args(payload)),
                "expected '$payload' to be refused",
            )
        }
    }

    // ---- the declared epoch argument, whatever tool declared it ------------

    @Test
    fun anEpochArgumentIsNormalisedForWhateverToolDeclaredIt() {
        val tool = FakeTool(
            name = "reminders.snooze",
            args = listOf(FakeTool.arg("due_epoch_ms", ArgType.NUMBER)),
        )

        val result = ToolArgsValidator.validate(tool, args("""{"due_epoch_ms":"1970-01-01T01:00Z"}"""))

        val ok = assertIs<ToolArgsResult.Ok>(result)
        assertEquals(
            3_600_000L,
            ok.args["due_epoch_ms"]?.jsonPrimitive?.longOrNull,
            "the conversion follows the declaration, so it is not a calendar-tool privilege",
        )
    }

    @Test
    fun anEpochWrittenAsAQuotedNumberStillBecomesANumber() {
        val tool = FakeTool(
            name = "reminders.snooze",
            args = listOf(FakeTool.arg("due_epoch_ms", ArgType.NUMBER)),
        )

        val ok = assertIs<ToolArgsResult.Ok>(
            ToolArgsValidator.validate(tool, args("""{"due_epoch_ms":"1735689600000"}""")),
        )

        assertEquals(1_735_689_600_000L, ok.args["due_epoch_ms"]?.jsonPrimitive?.longOrNull)
    }

    @Test
    fun anUnparseableEpochIsReportedAsAWrongTypeRatherThanAsAMissingArgument() {
        val tool = FakeTool(
            name = "reminders.snooze",
            args = listOf(FakeTool.arg("due_epoch_ms", ArgType.NUMBER)),
        )

        val invalid = assertIs<ToolArgsResult.Invalid>(
            ToolArgsValidator.validate(tool, args("""{"due_epoch_ms":"tomorrow morning"}""")),
        )

        assertEquals("due_epoch_ms", invalid.key)
        assertEquals(
            ArgType.NUMBER,
            invalid.expected,
            "the value was left alone, so the error names the real problem instead of inventing one",
        )
    }

    @Test
    fun anOrdinaryStringArgumentIsUntouchedByTheEpochRule() {
        val tool = FakeTool(
            name = "notes.append",
            args = listOf(
                FakeTool.arg("text"),
                FakeTool.arg("due_epoch_ms", ArgType.NUMBER, required = false),
            ),
        )

        val ok = assertIs<ToolArgsResult.Ok>(
            ToolArgsValidator.validate(tool, args("""{"text":"1970-01-01T01:00Z"}""")),
        )

        assertEquals("1970-01-01T01:00Z", ok.args["text"]?.jsonPrimitive?.content)
        assertTrue("due_epoch_ms" !in ok.args, "an absent optional epoch stays absent")
    }
}
