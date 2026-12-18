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
) : PlatformIntegrations {

    val contactQueries = mutableListOf<String>()
    val createdDrafts = mutableListOf<CalendarEventDraft>()
    val eventReads = mutableListOf<CalendarEventRef>()
    val rangeReads = mutableListOf<Pair<Long, Long>>()
    val appProbes = mutableListOf<TargetApp>()
    val permissionProbes = mutableListOf<PlatformPermission>()

    override suspend fun lookupContacts(query: String): List<ContactCandidate> {
        contactQueries += query
        return contacts
    }

    override suspend fun createCalendarEvent(draft: CalendarEventDraft): CalendarEventRef? {
        createdDrafts += draft
        return createdEventRef
    }

    override suspend fun readCalendarEvent(ref: CalendarEventRef): CalendarEvent? {
        eventReads += ref
        return events.firstOrNull { it.ref == ref }
    }

    override suspend fun readCalendarEvents(fromEpochMs: Long, toEpochMs: Long): List<CalendarEvent> {
        rangeReads += fromEpochMs to toEpochMs
        return events.filter { it.startEpochMs >= fromEpochMs && it.startEpochMs < toEpochMs }
    }

    override suspend fun isTargetAppInstalled(target: TargetApp): Boolean {
        appProbes += target
        return target in installedApps
    }

    override suspend fun isPermissionGranted(permission: PlatformPermission): Boolean {
        permissionProbes += permission
        return permission in grantedPermissions
    }

    override suspend fun isNetworkAvailable(): Boolean = networkAvailable

    override suspend fun hasExactAlarmPermission(): Boolean = exactAlarmPermissionHeld
}
