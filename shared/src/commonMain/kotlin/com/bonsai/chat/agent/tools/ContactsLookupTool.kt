package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.contacts.ContactPickCodec
import com.bonsai.chat.agent.platform.PlatformPermission
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * `contacts.lookup` — resolves a name to contact candidates from the device
 * address book, without asking and without choosing.
 *
 * Read-only by construction, and everything it declares is data the
 * orchestrator reads:
 *  - `sideEffect = NONE`, so it settles COMPLETED on success — the read is its
 *    own evidence (ADR 0006); no confirmation card, no Grant and no Action
 *    Receipt is involved, per the spec's per-tool verifiability table;
 *  - `confirmation = NEVER`, because reading changes nothing;
 *  - `retrySafety = IDEMPOTENT` and `backgroundCapable = true`, because the
 *    same lookup twice reads the same address book and nothing is displayed.
 *
 * The permission is asked at the moment the tool first needs it (ADR 0005),
 * never at startup, and a denial is a value: `FAILED` / `PERMISSION_DENIED`,
 * which the contacts phrase layer renders as "the permission is the reason" —
 * never an empty list dressed up as "no such contact".
 *
 * The payload shape is [ContactPickCodec]'s, shared with the phrase layer and
 * the parked pick: `query` on every result, `resolved` on a single match,
 * `candidates` on an ambiguous one. Several matches are `FAILED` /
 * `AMBIGUOUS` — the tool never picks, the user does. Name matching stays
 * literal on both platforms: a transliteration the address book does not
 * contain surfaces as `NO_MATCH`, not as a guess.
 */
class ContactsLookupTool : Tool {

    override val name: String = NAME

    override val description: String =
        "Look a person up in the device contacts by name."

    override val args: List<ToolArg> = listOf(
        ToolArg(
            name = ARG_NAME,
            type = ArgType.STRING,
            required = true,
            description = "The person's name, as the user said it.",
        ),
    )

    override val sideEffect: SideEffect = SideEffect.NONE

    override val confirmation: ConfirmationPolicy = ConfirmationPolicy.NEVER

    override val retrySafety: RetrySafety = RetrySafety.IDEMPOTENT

    override val verifiable: Boolean = false

    override val backgroundCapable: Boolean = true

    override val timeoutMs: Long = 10_000L

    // It asks for the contacts permission at first need, so the bound must cover
    // the user answering that dialog, not just the query.
    override val consentWaitMs: Long = CONSENT_WAIT_MS

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val name = (args[ARG_NAME] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (name.isEmpty()) {
            return ToolResult(
                ok = false,
                payload = JsonObject(emptyMap()),
                summary = "no name was supplied",
                failure = FailureKind.MISSING_ARGUMENT,
            )
        }

        // Permission before reading: held → read; missing → ask once, here,
        // at first need; still missing → an honest denial that names the
        // reason. An empty list is never allowed to mean "no such contact"
        // when the real reason is the permission.
        if (!ctx.integrations.isPermissionGranted(PlatformPermission.CONTACTS)) {
            val granted = runCatching {
                ctx.integrations.requestPermission(PlatformPermission.CONTACTS)
            }.getOrDefault(false)
            if (!granted) {
                return ToolResult(
                    ok = false,
                    payload = ContactPickCodec.failurePayload(name),
                    summary = "contacts permission was not granted",
                    failure = FailureKind.PERMISSION_DENIED,
                )
            }
        }

        val matches = runCatching { ctx.integrations.lookupContacts(name) }
            .getOrElse {
                return ToolResult(
                    ok = false,
                    payload = ContactPickCodec.failurePayload(name),
                    summary = "the contacts provider failed: ${it.message ?: it::class.simpleName}",
                    failure = FailureKind.PLATFORM_ERROR,
                )
            }

        return when {
            matches.isEmpty() -> ToolResult(
                ok = false,
                payload = ContactPickCodec.failurePayload(name),
                summary = "no contact matched \"$name\"",
                failure = FailureKind.NO_MATCH,
            )

            matches.size == 1 -> ToolResult(
                ok = true,
                payload = ContactPickCodec.resolvedPayload(name, matches.single()),
                summary = "resolved \"$name\" to one contact",
            )

            // Several people matched. The tool never picks: the numbered,
            // language-neutral list goes out in the payload and the turn
            // parks it for the user to answer.
            else -> ToolResult(
                ok = false,
                payload = ContactPickCodec.pickPayload(name, matches),
                summary = "${matches.size} contacts matched \"$name\"; the user picks",
                failure = FailureKind.AMBIGUOUS,
            )
        }
    }

    companion object {
        const val NAME = "contacts.lookup"
        const val ARG_NAME = "name"
    }
}
