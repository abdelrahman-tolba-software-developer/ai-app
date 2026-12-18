package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.testing.FakeTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reduction from validated arguments to the rows the card shows.
 *
 * ADR 0001 and ADR 0005 insist the card carries **resolved** values, never
 * placeholders. These tests pin that: declared arguments render verbatim in the
 * tool's declared order, an argument the model did not supply is simply absent
 * (never a stand-in), and labels read in the user's language.
 */
class ConfirmationFieldsTest {

    @Test
    fun declaredArgumentsRenderVerbatimInTheToolsDeclaredOrder() {
        val tool = sendTool()
        // JSON order is deliberately reversed against the declared order.
        val args = json("""{"message":"On my way","to":"Ahmed"}""")

        val fields = ConfirmationFields.resolve(tool, args, GrantLanguage.ENGLISH)

        assertEquals(listOf("Recipient", "Message"), fields.map { it.label }, "declared order, not JSON order")
        assertEquals(listOf("Ahmed", "On my way"), fields.map { it.value }, "the concrete values, verbatim")
    }

    @Test
    fun anArgumentTheModelDidNotSupplyIsAbsentRatherThanAPlaceholder() {
        val tool = sendTool()
        val args = json("""{"to":"Ahmed"}""")

        val fields = ConfirmationFields.resolve(tool, args, GrantLanguage.ENGLISH)

        assertEquals(1, fields.size, "only what was actually supplied is shown")
        assertEquals("Recipient", fields.single().label)
        assertTrue(fields.none { it.value.isBlank() }, "no blank or invented stand-in")
    }

    @Test
    fun labelsReadInTheUsersLanguage() {
        val tool = sendTool()
        val args = json("""{"to":"Ahmed","message":"On my way"}""")

        val arabic = ConfirmationFields.resolve(tool, args, GrantLanguage.ARABIC)

        assertEquals(listOf("المستلم", "الرسالة"), arabic.map { it.label })
        assertEquals(listOf("Ahmed", "On my way"), arabic.map { it.value }, "values are never translated")
    }

    @Test
    fun aListArgumentJoinsItsItemsAndStaysResolved() {
        val tool = FakeTool(name = "broadcast.send", args = listOf(FakeTool.arg("to")))
        val args = json("""{"to":["Ahmed","Sara"]}""")

        val fields = ConfirmationFields.resolve(tool, args, GrantLanguage.ENGLISH)

        assertEquals("Ahmed, Sara", fields.single().value)
    }

    private fun sendTool(): FakeTool = FakeTool(
        name = "whatsapp.send",
        args = listOf(FakeTool.arg("to"), FakeTool.arg("message")),
    )

    private fun json(body: String): JsonObject = Json.parseToJsonElement(body) as JsonObject
}
