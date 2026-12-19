package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.platform.TargetApp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * `whatsapp.open_chat` — prepares a message and hands it to WhatsApp.
 *
 * This is prepare-and-hand-off only, and the distinction is the whole point:
 * opening a chat with the text ready says nothing about sending it, so the step
 * settles `LAUNCHED` + `UNVERIFIABLE` and **no sentence for this tool ever
 * claims a message was sent**, in any language, in any outcome. The user reviews
 * the message in WhatsApp and presses the send control themselves; the assistant
 * cannot see whether they did and never says otherwise.
 *
 * An attachment or a voice message is refused with `UNSUPPORTED_CAPABILITY` and
 * an honest explanation — never silently dropped, and never worked around with a
 * hosted messaging integration or a fallback to another channel. Both optional
 * arguments are declared so a request that carries them survives validation and
 * reaches this refusal rather than being quietly discarded by the validator.
 *
 * A missing WhatsApp installation settles `FAILED` / `APP_NOT_INSTALLED` and says
 * so, rather than failing silently or routing the message somewhere else.
 *
 * Declared as data: `EXTERNAL` and foreground-only (ADR 0003) — it is never
 * dispatched from a background trigger, and the rest of the Plan stays alive
 * while WhatsApp is on screen; `NOT_IDEMPOTENT`, so it is never auto-retried and
 * a timeout settles `UNKNOWN`; `GRANTABLE`, so it asks once.
 */
class WhatsAppOpenChatTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Open a WhatsApp chat with your message ready for you to review."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_NUMBER,
            type = ArgType.STRING,
            required = true,
            // One rule and one wording across `phone.dial` and `sms.compose`.
            description = "Resolved phone number; look up a contact first if needed.",
        ),
        ToolArg(
            name = ARG_MESSAGE,
            type = ArgType.STRING,
            required = true,
            description = "The message text, verbatim, to leave ready in the chat.",
        ),
        ToolArg(
            name = ARG_ATTACHMENT,
            type = ArgType.STRING,
            required = false,
            description = "An attachment to include. Not supported — asking for one is refused.",
        ),
        ToolArg(
            name = ARG_VOICE_MESSAGE,
            type = ArgType.BOOLEAN,
            required = false,
            description = "Send a voice message instead of text. Not supported — asking for it is refused.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.EXTERNAL

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.GRANTABLE

    override val retrySafety: RetrySafety = RetrySafety.NOT_IDEMPOTENT

    override val verifiable: Boolean = false

    override val backgroundCapable: Boolean = false

    override val timeoutMs: Long = 10_000L

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val number = (args[ARG_NUMBER] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val message = (args[ARG_MESSAGE] as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (number.isEmpty() || message.isBlank()) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "a recipient number and a message are both required",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        // The same rule `phone.dial` and `sms.compose` apply, before the
        // capability probe: handing "Sara" to a wa.me link reaches a digit filter
        // that returns false, and the step would settle as though WhatsApp had
        // refused — when what is missing is the number.
        if (!PhoneNumber.diallable(number)) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "\"$number\" is not a diallable phone number",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        // Refuse an unsupported capability loudly rather than dropping it: the
        // user asked for something this tool cannot do, and a chat opened without
        // the attachment they wanted would be a silent lie. No fallback channel
        // and no hosted integration is attempted.
        val attachment = (args[ARG_ATTACHMENT] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val voiceMessage = (args[ARG_VOICE_MESSAGE] as? JsonPrimitive)?.booleanOrNull ?: false
        if (attachment.isNotEmpty() || voiceMessage) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "attachments and voice messages are not supported, so nothing was opened",
                failure = FailureKind.UNSUPPORTED_CAPABILITY,
            )
        }

        // Capability before hand-off: a device without WhatsApp gets a truthful
        // failure, never an exception and never a rerouted message.
        if (!ctx.integrations.isTargetAppInstalled(TargetApp.WHATSAPP)) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "WhatsApp is not installed",
                failure = FailureKind.APP_NOT_INSTALLED,
            )
        }

        val opened = runCatching { ctx.integrations.openWhatsAppChat(number, message) }
            .getOrDefault(false)
        if (!opened) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "the system refused the WhatsApp hand-off",
                failure = FailureKind.PLATFORM_ERROR,
            )
        }

        return ToolResult(
            ok = true,
            payload = buildJsonObject {
                put(ARG_NUMBER, number)
                put(ARG_MESSAGE, message)
            },
            // One line for the plan state block. It states the chat was opened
            // with the message ready — never that anything was sent.
            summary = "opened WhatsApp with the message ready for review",
        )
    }

    companion object {
        const val NAME: String = "whatsapp.open_chat"
        const val ARG_NUMBER: String = "number"
        const val ARG_MESSAGE: String = "message"
        const val ARG_ATTACHMENT: String = "attachment"
        const val ARG_VOICE_MESSAGE: String = "voice_message"
    }
}
