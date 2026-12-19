package com.bonsai.chat.agent.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** External hand-offs never claim delivery and always pass through the grant gate. */
abstract class ComposeTool : Tool {
    override val sideEffect = SideEffect.EXTERNAL
    override val confirmation = ConfirmationPolicy.GRANTABLE
    override val retrySafety = RetrySafety.NOT_IDEMPOTENT
    override val verifiable = false
    override val backgroundCapable = false
    override val timeoutMs = 10_000L

    protected fun text(args: JsonObject, key: String) =
        (args[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    protected fun result(args: JsonObject, accepted: Boolean) = ToolResult(
        accepted, args, if (accepted) "Opened for review; delivery is not observed" else "The system refused the hand-off",
        if (accepted) null else FailureKind.PLATFORM_ERROR,
    )
    protected fun missing(args: JsonObject) = ToolResult(false, args, "Required details are missing", FailureKind.MISSING_ARGUMENT)
}

/**
 * `app.open` — launches an application's own front door and nothing more.
 *
 * There is no payload here to review, so the step says only that the app was
 * opened: `UNVERIFIABLE` on both platforms, because what the user
 * does next inside that app is never observable from here. An app outside the
 * declared set answers `UNSUPPORTED_CAPABILITY` rather than guessing a launch
 * target, and a missing app answers `APP_NOT_INSTALLED`.
 */
class AppOpenTool : ComposeTool() {
    override val name: String = NAME
    override val description = "Open an app: whatsapp, maps, calendar, phone, messages, or mail."
    override val args = listOf(ToolArg(ARG_APP, ArgType.STRING, true, "One of whatsapp, maps, calendar, phone, messages, mail."))
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val app = text(args, ARG_APP).trim().lowercase()
        if (app !in SUPPORTED) {
            return ToolResult(false, args, "Unsupported app", FailureKind.UNSUPPORTED_CAPABILITY)
        }
        return result(args, ctx.integrations.openApp(app))
    }

    companion object {
        const val NAME: String = "app.open"
        const val ARG_APP: String = "app"

        /** The apps a launch can be aimed at; anything else is refused. */
        val SUPPORTED: Set<String> = setOf("whatsapp", "maps", "calendar", "phone", "messages", "mail")
    }
}

/**
 * `sms.compose` — opens Messages with the number and the exact text ready.
 *
 * The recipient is a resolved number, not a name: the model is told to run
 * `contacts.lookup` first, and a value that is not diallable settles
 * `MISSING_ARGUMENT` so the turn asks for the number instead of handing a name
 * to the system composer, which would silently drop the draft's target. The
 * message text is passed through verbatim — trimming it would make the
 * confirmed card show something other than what gets composed.
 */
class SmsComposeTool : ComposeTool() {
    override val name: String = NAME
    override val description = "Open Messages with a recipient and message ready for the user to review and send."
    override val args = listOf(
        ToolArg(ARG_RECIPIENT, ArgType.STRING, true, "Resolved phone number; look up a contact first if needed."),
        ToolArg(ARG_MESSAGE, ArgType.STRING, true, "Exact message text, not a paraphrase."),
    )
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val recipient = text(args, ARG_RECIPIENT).trim()
        val message = text(args, ARG_MESSAGE)
        if (!isDiallableNumber(recipient) || message.isBlank()) return missing(args)
        return result(args, ctx.integrations.composeSms(recipient, message))
    }

    companion object {
        const val NAME: String = "sms.compose"
        const val ARG_RECIPIENT: String = "recipient"
        const val ARG_MESSAGE: String = "message"

        /**
         * True when [raw] can reach a carrier. The rule is [PhoneNumber]'s, shared
         * with `phone.dial` and `whatsapp.open_chat` so one string is a number for
         * every tool or a number for none of them.
         */
        fun isDiallableNumber(raw: String): Boolean = PhoneNumber.diallable(raw)
    }
}

/**
 * `email.compose` — opens Mail with the address, subject and body ready.
 *
 * One recipient only: an address list would show the user a card naming the
 * first address while composing to several, so a value carrying a second
 * address, a space or a control character settles `MISSING_ARGUMENT` and the
 * turn asks which recipient it means. The subject and body travel verbatim and
 * are percent-encoded by the platform layer, so a body containing `&` or `=`
 * stays one value rather than becoming extra headers.
 */
class EmailComposeTool : ComposeTool() {
    override val name: String = NAME
    override val description = "Open Mail with an email ready for the user to review and send."
    override val args = listOf(
        ToolArg(ARG_TO, ArgType.STRING, true, "Resolved email address; look up the contact first if needed."),
        ToolArg(ARG_SUBJECT, ArgType.STRING, true, "Email subject."),
        ToolArg(ARG_BODY, ArgType.STRING, true, "Exact email body."),
    )
    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val to = text(args, ARG_TO).trim()
        val subject = text(args, ARG_SUBJECT)
        val body = text(args, ARG_BODY)
        if (!isSingleAddress(to) || subject.isBlank() || body.isBlank()) return missing(args)
        return result(args, ctx.integrations.composeEmail(to, subject, body))
    }

    companion object {
        const val NAME: String = "email.compose"
        const val ARG_TO: String = "to"
        const val ARG_SUBJECT: String = "subject"
        const val ARG_BODY: String = "body"

        /**
         * Characters that would change the meaning of a `mailto:` URL instead of
         * being part of an address: a list separator, a header break, an escape
         * prefix or a URI delimiter.
         */
        private const val FORBIDDEN = " \t\r\n;,:/?#&=%\"'<>[]\\"

        /**
         * True when [raw] is exactly one address: `local@host.tld` with no
         * character from [FORBIDDEN], so the composer gets the recipient the card
         * named and nothing else.
         */
        fun isSingleAddress(raw: String): Boolean =
            raw.none { it in FORBIDDEN } && raw.matches(Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"))
    }
}
