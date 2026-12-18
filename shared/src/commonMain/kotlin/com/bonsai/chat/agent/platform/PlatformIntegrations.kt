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

    /** Read-back by reference — the only way a write can be reported as verified. */
    suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent?

    /** Events whose start falls inside `[fromEpochMs, toEpochMs)`. */
    suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent>

    suspend fun isTargetAppInstalled(target: TargetApp): Boolean

    suspend fun isPermissionGranted(permission: PlatformPermission): Boolean

    suspend fun isNetworkAvailable(): Boolean

    /** Exact timing is only ever used when the user granted this themselves. */
    suspend fun hasExactAlarmPermission(): Boolean
}

data class ContactCandidate(
    val id: String,
    val displayName: String,
    val phoneNumbers: List<String> = emptyList(),
    val postalAddress: String? = null,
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
enum class PlatformPermission { CONTACTS, CALENDAR, NOTIFICATIONS }

/**
 * What the seam returns on a platform that has not implemented a capability
 * yet, and what a device without the target application degrades to: every
 * probe reports absent and every lookup returns nothing.
 */
object AbsentPlatformIntegrations : PlatformIntegrations {
    override suspend fun lookupContacts(query: String): List<ContactCandidate> = emptyList()
    override suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef? = null
    override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? = null
    override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> = emptyList()
    override suspend fun isTargetAppInstalled(target: TargetApp): Boolean = false
    override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean = false
    override suspend fun isNetworkAvailable(): Boolean = false
    override suspend fun hasExactAlarmPermission(): Boolean = false
}

/** Platform bindings; both platforms bind the same common interface. */
expect fun platformIntegrations(): PlatformIntegrations
