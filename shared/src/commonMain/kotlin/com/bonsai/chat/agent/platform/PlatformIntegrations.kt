package com.bonsai.chat.agent.platform

/**
 * The seam between agent tools and the two operating systems.
 *
 * Tools never touch a platform API directly: they call this interface, which is
 * declared in common code and bound per platform through [platformIntegrations]
 * — the same shape as `platformTts()` / `platformStt()`.
 *
 * Every capability degrades to a value rather than an exception, so a device
 * without the target application or without a permission produces a truthful
 * failure the tool can report, never a crash.
 */
interface PlatformIntegrations {

    /** Contact candidates matching [query]; empty when nothing matches. */
    suspend fun lookupContacts(query: String): List<ContactCandidate>

    /** The reference the calendar returned, or null when the platform refused the write. */
    suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef?

    /**
     * Applies [draft] to the event behind [ref].
     *
     * True only when the provider accepted the change; false when it refused or
     * could not find the event. This is the write acknowledgement alone — it is
     * never proof the change took, which is why the update tool re-reads by
     * [ref] afterwards and only a matching read-back settles `VERIFIED`.
     */
    suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean

    /**
     * Removes the event behind [ref].
     *
     * True only when the provider accepted the removal; false when it refused or
     * could not find the event. As with an update this is the acknowledgement
     * alone: the delete tool confirms absence by re-reading [ref] and settles
     * `VERIFIED` only when the event is genuinely gone.
     */
    suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean

    /**
     * Read-back by reference — the only way a write can be reported as verified.
     *
     * The event when it is present, and null when it is genuinely absent. A real
     * read failure — access lost, provider unreachable — is surfaced as a thrown
     * error rather than a null, so a caller can tell "confirmed absent" (null)
     * from "could not be re-read" (throw) and never report the second as a
     * verified deletion.
     */
    suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent?

    /** Events whose start falls inside `[fromEpochMs, toEpochMs)`. */
    suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent>

    /**
     * Hands a Maps search for [query] to the platform's maps application.
     *
     * True when the hand-off was accepted, false when the system refused it or
     * no maps application can handle it. Nothing about what the user then does
     * inside Maps can be read back, which is why the Maps tools declare
     * themselves unverifiable and settle `LAUNCHED` + `UNVERIFIABLE`.
     */
    suspend fun openMapsSearch(query: String): Boolean

    /**
     * Hands [destination] to the platform's maps application as a navigation
     * route rather than a bare search.
     *
     * True when the hand-off was accepted, false when the system refused it or
     * no maps application can handle it. Whether routing actually starts, and
     * what the user does next, can never be read back, which is why the
     * navigation tool declares itself unverifiable and settles `LAUNCHED` +
     * `UNVERIFIABLE`. The destination arrives already resolved and already
     * confirmed — the confirmation card, not this call, is what stops the
     * assistant routing to the wrong place.
     */
    suspend fun openMapsNavigation(destination: String): Boolean

    /**
     * Opens the dialler with [number] filled in.
     *
     * When [placeCall] is false this is the default path: the dialler opens
     * with the number ready and the user presses call themselves, so no call
     * permission is involved and no call the user did not consciously place is
     * ever made. When [placeCall] is true the platform is asked to place the
     * call directly; that path is reached only under a standing Grant *and*
     * only when the OS call permission is held, both checked by the caller
     * before this is invoked. True when the hand-off was accepted. Nothing
     * about whether a call connected can be read back — no call state is ever
     * read — so the dial tool settles `LAUNCHED` + `UNVERIFIABLE`.
     */
    suspend fun openDialer(number: String, placeCall: Boolean): Boolean

    /**
     * Opens a WhatsApp chat with the contact behind [number] and [prefilledText]
     * ready in the composer.
     *
     * This is prepare-and-hand-off only: it opens the chat for the user to
     * review and send. True when the hand-off was accepted, false when WhatsApp
     * is absent or the system refused. Opening a chat says nothing about
     * sending, and nothing about a send can ever be read back, so the WhatsApp
     * tool settles `LAUNCHED` + `UNVERIFIABLE` and no sentence for it ever
     * claims a message was sent.
     */
    suspend fun openWhatsAppChat(number: String, prefilledText: String): Boolean

    /**
     * Launches the application named by [app] (`whatsapp`, `maps`, `calendar`,
     * `phone`, `messages`, `mail`) at its own front door.
     *
     * No payload crosses this boundary, so there is nothing for the user to
     * review and nothing to read back: true only when the platform accepted the
     * launch, and the step settles `UNVERIFIABLE` — the app being open is the
     * whole claim.
     */
    suspend fun openApp(app: String): Boolean = false

    /**
     * Opens the system SMS composer with [recipient] and [message] ready.
     *
     * Prepare-and-hand-off exactly as [openWhatsAppChat]: the user reviews and
     * presses send, and whether they did is never observable here. True when the
     * platform presented the composer.
     */
    suspend fun composeSms(recipient: String, message: String): Boolean = false

    /**
     * Opens the system mail composer with [to], [subject] and [body] ready.
     *
     * One recipient, because a card that names the first address while
     * composing to a list would be showing something other than what it sends.
     * The text is composed verbatim and encoded by the platform layer so it
     * cannot become additional headers. True when the composer was presented;
     * no send is ever read back.
     */
    suspend fun composeEmail(to: String, subject: String, body: String): Boolean = false

    suspend fun isTargetAppInstalled(target: TargetApp): Boolean

    suspend fun isPermissionGranted(permission: PlatformPermission): Boolean

    /**
     * Asks the operating system for [permission] at the moment a tool first
     * needs it (ADR 0005) — never at startup and never as a side effect of
     * enabling the assistant.
     *
     * The call answers when the user's answer is known. Android shows the system
     * dialog and suspends until its result arrives (or the screen is destroyed,
     * which is a denial rather than a lie); iOS awaits the framework's own
     * completion. True only when the permission is held by the time the call
     * returns. A platform that cannot show a dialog for [permission] answers
     * false at once, and the tool reports `PERMISSION_DENIED` naming that reason
     * — never a silent retry and never a guessed grant.
     *
     * An OS permission is never a substitute for a Grant, and requesting one
     * creates no Grant.
     */
    suspend fun requestPermission(permission: PlatformPermission): Boolean

    suspend fun isNetworkAvailable(): Boolean

    /** Exact timing is only ever used when the user granted this themselves. */
    suspend fun hasExactAlarmPermission(): Boolean
}

data class ContactCandidate(
    val id: String,
    val displayName: String,
    val phoneNumbers: List<String> = emptyList(),
    val postalAddress: String? = null,
    val emailAddresses: List<String> = emptyList(),
)

data class CalendarEventRef(val id: String)

data class CalendarEventDraft(
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
)

data class CalendarEvent(
    val ref: CalendarEventRef,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
)

/** Applications the assistant can hand off to, and therefore probe for. */
enum class TargetApp { DIALER, WHATSAPP, MAPS, CALENDAR }

/** OS-level consent to touch a system store — never a substitute for a grant. */
enum class PlatformPermission { CONTACTS, CALENDAR, CALENDAR_WRITE, NOTIFICATIONS, CALL }

/**
 * What the seam returns on a platform that has not implemented a capability
 * yet, and what a device without the target application degrades to: every
 * probe reports absent and every lookup returns nothing.
 */
object AbsentPlatformIntegrations : PlatformIntegrations {
    override suspend fun lookupContacts(query: String): List<ContactCandidate> = emptyList()
    override suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef? = null
    override suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean = false
    override suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean = false
    override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? = null
    override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> = emptyList()
    override suspend fun openMapsSearch(query: String): Boolean = false
    override suspend fun openMapsNavigation(destination: String): Boolean = false
    override suspend fun openDialer(number: String, placeCall: Boolean): Boolean = false
    override suspend fun openWhatsAppChat(number: String, prefilledText: String): Boolean = false
    override suspend fun openApp(app: String): Boolean = false
    override suspend fun composeSms(recipient: String, message: String): Boolean = false
    override suspend fun composeEmail(to: String, subject: String, body: String): Boolean = false
    override suspend fun isTargetAppInstalled(target: TargetApp): Boolean = false
    override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = false
    override suspend fun requestPermission(permission: PlatformPermission): Boolean = false
    override suspend fun isNetworkAvailable(): Boolean = false
    override suspend fun hasExactAlarmPermission(): Boolean = false
}

/** Platform bindings; both platforms bind the same common interface. */
expect fun platformIntegrations(): PlatformIntegrations
