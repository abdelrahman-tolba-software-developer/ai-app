package com.bonsai.chat.agent.grants

import com.bonsai.chat.agent.calendar.IsoDateTime
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.platform.localTimezoneOffsetMinutes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Turns a tool call's already-validated arguments into the resolved rows the
 * confirmation card shows.
 *
 * ADR 0001 and ADR 0005 both insist the card carries **resolved** values, never
 * placeholders: the recipient's number, the message text verbatim, the
 * destination, the event title. This object is the single place that reduction
 * happens, so "the card shows what the step will actually use" is a property of
 * one function rather than something each tool has to remember to format.
 *
 * It reads only what the validator already accepted: the declared [Tool.args]
 * give the order and the label, and the validated [JsonObject] gives the value.
 * An argument the model did not supply is simply not shown — it cannot be, and
 * inventing a stand-in would be exactly the placeholder the ADR forbids.
 */
internal object ConfirmationFields {

    /**
     * The resolved rows for [tool] at [args], in the tool's declared argument
     * order, each labelled in [language]. Only arguments actually present are
     * rendered; a present argument always renders to its concrete value.
     */
    fun resolve(tool: Tool, args: JsonObject, language: GrantLanguage): List<ResolvedField> =
        tool.args.mapNotNull { arg ->
            val element = args[arg.name] ?: return@mapNotNull null
            val value = if (arg.name.endsWith("_epoch_ms")) {
                // A raw epoch means nothing on a card the user is approving, so the
                // row shows the same date-shaped text the prompt was given, in the
                // device's own zone. Any other shape stays as the plain render.
                (element as? JsonPrimitive)?.content?.toLongOrNull()?.let { epoch ->
                    IsoDateTime.formatEpochStamp(epoch, localTimezoneOffsetMinutes(epoch))
                } ?: render(element)
            } else render(element)
            if (value.isBlank()) return@mapNotNull null
            ResolvedField(label = GrantPhrases.fieldLabel(arg.name, language), value = value)
        }

    /**
     * Renders one JSON argument to the text the card shows. A string is shown
     * verbatim — the message text is never truncated, escaped or paraphrased,
     * because the user is approving that exact text. Numbers and booleans show
     * their literal; a list joins its items; an object falls back to its JSON,
     * which is still a resolved value rather than a placeholder.
     */
    private fun render(element: JsonElement): String = when (element) {
        is JsonPrimitive -> element.contentOrNull ?: element.toString()
        is JsonArray -> element.joinToString(separator = ", ") { render(it) }
        is JsonObject -> element.toString()
    }
}
