package com.bonsai.chat.agent.testing

import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventDraft
import com.bonsai.chat.agent.platform.CalendarEventRef
import com.bonsai.chat.agent.platform.ContactCandidate
import com.bonsai.chat.agent.platform.PlatformIntegrations
import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.platform.TargetApp

/**
 * Hand-written [PlatformIntegrations] with scripted state and a log of every
 * call, so capability probes, contact candidates and calendar read-back are
 * asserted in commonTest without a device.
 *
 * Everything is opt-in: a test that forgets to script a capability gets the
 * absent answer, never an accidental success.
 */
class FakePlatformIntegrations(
    var contacts: List<ContactCandidate> = emptyList(),
    /** What a calendar create returns; null models a platform that refused the write. */
    var createdEventRef: CalendarEventRef? = CalendarEventRef("evt-1"),
    var events: List<CalendarEvent> = emptyList(),
    var installedApps: Set<TargetApp> = emptySet(),
    var grantedPermissions: Set<PlatformPermission> = emptySet(),
    var networkAvailable: Boolean = true,
    /** Off by default: exact timing is only used when the user granted it. */
    var exactAlarmPermissionHeld: Boolean = false,
    /**
     * What a Maps hand-off answers. Absent by default, like every other
     * capability here: a test that forgets to script it gets the refusal, never
     * an accidental success.
     */
    var mapsSearchAccepted: Boolean = false,
    /**
     * What a Maps navigation hand-off answers. Absent by default, like every
     * other capability here.
     */
    var mapsNavigationAccepted: Boolean = false,
    /** What a dialler hand-off answers. Absent by default. */
    var dialerAccepted: Boolean = false,
    /** What a WhatsApp chat hand-off answers. Absent by default. */
    var whatsAppAccepted: Boolean = false,
    /** What a compose hand-off (app launch, SMS or email draft) answers. Absent by default. */
    var handOffAccepted: Boolean = false,
    /**
     * What a runtime permission request answers. Absent by default: a test
     * that forgets to script it gets the denial, never an accidental grant.
     */
    var permissionRequestGranted: Boolean = false,
    /**
     * What a calendar update write answers. Absent by default, like every other
     * write capability here: a test that forgets to script it gets the refusal,
     * never an accidental success. This is the acknowledgement alone — whether
     * the change is *verified* still depends on the read-back matching.
     */
    var updateAccepted: Boolean = false,
    /**
     * What a calendar delete write answers. Absent by default. As with an update
     * this is the acknowledgement alone; a verified delete still needs the
     * read-back to confirm absence.
     */
    var deleteAccepted: Boolean = false,
) : PlatformIntegrations {

    val contactQueries = mutableListOf<String>()
    val createdDrafts = mutableListOf<CalendarEventDraft>()
    val eventReads = mutableListOf<CalendarEventRef>()
    val rangeReads = mutableListOf<Pair<Long, Long>>()

    /** Every calendar update dispatched, in order, as (reference, new draft). */
    val updatedEvents = mutableListOf<Pair<CalendarEventRef, CalendarEventDraft>>()

    /** Every calendar delete dispatched, in order, by reference. */
    val deletedEvents = mutableListOf<CalendarEventRef>()

    val appProbes = mutableListOf<TargetApp>()
    val permissionProbes = mutableListOf<PlatformPermission>()

    /** Every runtime permission requested, in order. */
    val permissionRequests = mutableListOf<PlatformPermission>()

    /** Every Maps search handed off, in order. */
    val mapsQueries = mutableListOf<String>()

    /** Every Maps navigation destination handed off, in order. */
    val navigationDestinations = mutableListOf<String>()

    /** Every dialler hand-off, in order, as (number, placeCall). */
    val dialerRequests = mutableListOf<Pair<String, Boolean>>()

    /** Every WhatsApp chat hand-off, in order, as (number, prefilledText). */
    val whatsAppChats = mutableListOf<Pair<String, String>>()

    /** Every app launch, in order, by the name the model asked for. */
    val openedApps = mutableListOf<String>()

    /** Every SMS draft handed to the composer, in order, as (recipient, message). */
    val smsDrafts = mutableListOf<Pair<String, String>>()

    /** Every email draft handed to the composer, in order, as (to, subject, body). */
    val emailDrafts = mutableListOf<Triple<String, String, String>>()

    override suspend fun lookupContacts(query: String): List<ContactCandidate> {
        contactQueries += query
        return contacts
    }

    override suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef? {
        createdDrafts += draft
        return createdEventRef
    }

    override suspend fun updateCalendarEvent(ref: CalendarEventRef, draft: CalendarEventDraft): Boolean {
        updatedEvents += ref to draft
        // Model a real provider: an accepted update changes what a later read-back
        // by [ref] returns, so a verified update is testable from scripted state.
        if (updateAccepted) {
            events = events.map {
                if (it.ref == ref) {
                    CalendarEvent(ref, draft.title, draft.startEpochMs, draft.endEpochMs)
                } else {
                    it
                }
            }
        }
        return updateAccepted
    }

    override suspend fun deleteCalendarEvent(ref: CalendarEventRef): Boolean {
        deletedEvents += ref
        // Model a real provider: an accepted delete removes the event, so a later
        // read-back by [ref] confirms absence and a verified delete is testable.
        if (deleteAccepted) {
            events = events.filterNot { it.ref == ref }
        }
        return deleteAccepted
    }

    override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? {
        eventReads += ref
        return events.firstOrNull { it.ref == ref }
    }

    override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> {
        rangeReads += fromEpochMs to toEpochMs
        return events.filter { it.startEpochMs >= fromEpochMs && it.startEpochMs < toEpochMs }
    }

    override suspend fun openMapsSearch(query: String): Boolean {
        mapsQueries += query
        return mapsSearchAccepted
    }

    override suspend fun openMapsNavigation(destination: String): Boolean {
        navigationDestinations += destination
        return mapsNavigationAccepted
    }

    override suspend fun openDialer(number: String, placeCall: Boolean): Boolean {
        dialerRequests += number to placeCall
        return dialerAccepted
    }

    override suspend fun openWhatsAppChat(number: String, prefilledText: String): Boolean {
        whatsAppChats += number to prefilledText
        return whatsAppAccepted
    }

    override suspend fun openApp(app: String): Boolean {
        openedApps += app
        return handOffAccepted
    }

    override suspend fun composeSms(recipient: String, message: String): Boolean {
        smsDrafts += recipient to message
        return handOffAccepted
    }

    override suspend fun composeEmail(to: String, subject: String, body: String): Boolean {
        emailDrafts += Triple(to, subject, body)
        return handOffAccepted
    }

    override suspend fun isTargetAppInstalled(target: TargetApp): Boolean {
        appProbes += target
        return target in installedApps
    }

    override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean {
        permissionProbes += permission
        return permission in grantedPermissions
    }

    override suspend fun requestPermission(permission: PlatformPermission): Boolean {
        permissionRequests += permission
        return permissionRequestGranted
    }

    override suspend fun isNetworkAvailable(): Boolean = networkAvailable

    override suspend fun hasExactAlarmPermission(): Boolean = exactAlarmPermissionHeld
}
