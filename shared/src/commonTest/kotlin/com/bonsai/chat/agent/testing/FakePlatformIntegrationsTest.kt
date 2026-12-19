package com.bonsai.chat.agent.testing

import com.bonsai.chat.agent.platform.AbsentPlatformIntegrations
import com.bonsai.chat.agent.platform.CalendarEvent
import com.bonsai.chat.agent.platform.CalendarEventDraft
import com.bonsai.chat.agent.platform.CalendarEventRef
import com.bonsai.chat.agent.platform.ContactCandidate
import com.bonsai.chat.agent.platform.PlatformPermission
import com.bonsai.chat.agent.platform.TargetApp
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The fake integrations stand in for both operating systems, so their scripting is tested itself. */
class FakePlatformIntegrationsTest {

    private val ahmed = ContactCandidate(
        id = "c-1",
        displayName = "Ahmed Mansour",
        phoneNumbers = listOf("+201000000000"),
    )

    private val standup = CalendarEvent(
        ref = CalendarEventRef("evt-1"),
        title = "Stand-up",
        startEpochMs = 1_000L,
        endEpochMs = 2_000L,
    )

    private val review = CalendarEvent(
        ref = CalendarEventRef("evt-2"),
        title = "Review",
        startEpochMs = 5_000L,
        endEpochMs = 6_000L,
    )

    @Test
    fun contactLookupReturnsScriptedCandidatesAndRecordsTheQuery() = runTest {
        val integrations = FakePlatformIntegrations(contacts = listOf(ahmed))

        assertEquals(listOf(ahmed), integrations.lookupContacts("Ahmed"))
        assertEquals(listOf("Ahmed"), integrations.contactQueries)
    }

    @Test
    fun calendarCreateReturnsTheScriptedReference() = runTest {
        val integrations = FakePlatformIntegrations()
        val draft = CalendarEventDraft("Stand-up", 1_000L, 2_000L)

        assertEquals(CalendarEventRef("evt-1"), integrations.createCalendarEvent(draft))
        assertEquals(listOf(draft), integrations.createdDrafts)
    }

    @Test
    fun calendarCreateCanModelAPlatformThatRefusedTheWrite() = runTest {
        val integrations = FakePlatformIntegrations(createdEventRef = null)

        assertNull(integrations.createCalendarEvent(CalendarEventDraft("Stand-up", 1_000L, 2_000L)))
    }

    @Test
    fun readBackByReferenceFindsTheScriptedEvent() = runTest {
        val integrations = FakePlatformIntegrations(events = listOf(standup, review))

        assertEquals(standup, integrations.readCalendarEvent(CalendarEventRef("evt-1")))
        assertNull(integrations.readCalendarEvent(CalendarEventRef("missing")))
        assertEquals(2, integrations.eventReads.size)
    }

    @Test
    fun dateRangeReadReturnsOnlyEventsInsideTheRange() = runTest {
        val integrations = FakePlatformIntegrations(events = listOf(standup, review))

        val inside = integrations.readCalendarEvents(0L, 3_000L)

        assertEquals(listOf(standup), inside)
        assertEquals(listOf(0L to 3_000L), integrations.rangeReads)
    }

    @Test
    fun capabilityProbesReportScriptedState() = runTest {
        val integrations = FakePlatformIntegrations(
            installedApps = setOf(TargetApp.WHATSAPP),
            grantedPermissions = setOf(PlatformPermission.CONTACTS),
            networkAvailable = false,
            exactAlarmPermissionHeld = true,
        )

        assertTrue(integrations.isTargetAppInstalled(TargetApp.WHATSAPP))
        assertFalse(integrations.isTargetAppInstalled(TargetApp.MAPS))
        assertTrue(integrations.isPermissionGranted(PlatformPermission.CONTACTS))
        assertFalse(integrations.isPermissionGranted(PlatformPermission.CALENDAR))
        assertFalse(integrations.isNetworkAvailable())
        assertTrue(integrations.hasExactAlarmPermission())
    }

    @Test
    fun probesAreRecordedForLaterAssertions() = runTest {
        val integrations = FakePlatformIntegrations()

        integrations.isTargetAppInstalled(TargetApp.DIALER)
        integrations.isPermissionGranted(PlatformPermission.CALENDAR)

        assertEquals(listOf(TargetApp.DIALER), integrations.appProbes)
        assertEquals(listOf(PlatformPermission.CALENDAR), integrations.permissionProbes)
    }

    @Test
    fun composeHandOffsAreOffByDefaultAndRecordWhatTheyWereGiven() = runTest {
        val declined = FakePlatformIntegrations()
        assertFalse(declined.openApp("maps"))
        assertFalse(declined.composeSms("+15550101234", "Hi"))
        assertFalse(declined.composeEmail("a@b.co", "S", "B"))
        assertEquals(1, declined.openedApps.size, "the attempt is recorded even when refused")
        assertEquals(1, declined.smsDrafts.size)
        assertEquals(1, declined.emailDrafts.size)

        val accepted = FakePlatformIntegrations(handOffAccepted = true)
        assertTrue(accepted.composeSms("+15550101234", "Hi"))
        assertTrue(accepted.composeEmail("a@b.co", "S", "B"))
        assertTrue(accepted.openApp("whatsapp"))
        assertEquals(listOf("whatsapp"), accepted.openedApps)
        assertEquals(listOf("+15550101234" to "Hi"), accepted.smsDrafts)
        assertEquals(listOf(Triple("a@b.co", "S", "B")), accepted.emailDrafts)
    }

    @Test
    fun absentIntegrationsReportEveryCapabilityMissing() = runTest {
        assertTrue(AbsentPlatformIntegrations.lookupContacts("Ahmed").isEmpty())
        assertNull(AbsentPlatformIntegrations.createCalendarEvent(CalendarEventDraft("t", 0L, 1L)))
        assertNull(AbsentPlatformIntegrations.readCalendarEvent(CalendarEventRef("evt-1")))
        assertTrue(AbsentPlatformIntegrations.readCalendarEvents(0L, 10L).isEmpty())
        assertFalse(AbsentPlatformIntegrations.isTargetAppInstalled(TargetApp.WHATSAPP))
        assertFalse(AbsentPlatformIntegrations.isPermissionGranted(PlatformPermission.CONTACTS))
        assertFalse(AbsentPlatformIntegrations.isNetworkAvailable())
        assertFalse(AbsentPlatformIntegrations.hasExactAlarmPermission())
        assertFalse(AbsentPlatformIntegrations.openApp("maps"))
        assertFalse(AbsentPlatformIntegrations.composeSms("+15550101234", "Hi"))
        assertFalse(AbsentPlatformIntegrations.composeEmail("a@b.co", "S", "B"))
    }
}
