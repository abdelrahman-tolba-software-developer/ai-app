package com.bonsai.chat.agent.platform

import com.bonsai.chat.agent.schedule.TimingMode
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.NSDateComponents
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNUserNotificationCenter
import kotlin.coroutines.resume
import kotlin.time.Instant

/** iOS binding for the schedule seam: local notifications, no background tasks. */
@OptIn(ExperimentalForeignApi::class)
actual fun platformScheduler(): PlatformScheduler = IosPlatformScheduler

/**
 * Arms reminders as local calendar notifications.
 *
 * A `UNCalendarNotificationTrigger` is exact by system design — the platform has
 * no inexact mode to ask for — so [arm] always reports [TimingMode.EXACT] and
 * the shared service states that truthfully instead of repeating the Android
 * tolerance sentence. Nothing here asks for anything: there is no background
 * task, no `BGTaskScheduler` registration and no background mode.
 *
 * Pending requests survive a reboot, and no callback arrives when one fires,
 * which is why the shared layer reconciles on the next foreground pass rather
 * than trusting the notification to report back.
 */
@OptIn(ExperimentalForeignApi::class)
object IosPlatformScheduler : PlatformScheduler {

    private val center: UNUserNotificationCenter
        get() = UNUserNotificationCenter.currentNotificationCenter()

    /** True: a local calendar trigger has no inexact mode on this platform. */
    override suspend fun exactTimingAvailable(): Boolean = true

    override suspend fun arm(request: TriggerRequest): ArmResult? {
        // The components are computed in the device's own zone and the trigger
        // carries no explicit time zone, so the platform reads them as local
        // wall-clock time — which is what a reminder means to a user.
        val zone = TimeZone.currentSystemDefault()
        val local = Instant.fromEpochMilliseconds(request.atEpochMs).toLocalDateTime(zone)
        val components = NSDateComponents().apply {
            year = local.year.toLong()
            month = (local.month.ordinal + 1).toLong()
            day = local.day.toLong()
            hour = local.hour.toLong()
            minute = local.minute.toLong()
            second = 0L
        }
        val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(
            components,
            repeats = false,
        )
        val content = UNMutableNotificationContent().apply {
            setTitle(request.title)
            setBody(request.body)
        }
        val notification = UNNotificationRequest.requestWithIdentifier(request.id, content, trigger)
        if (!add(notification)) return null
        return ArmResult(
            id = request.id,
            atEpochMs = request.atEpochMs,
            timingMode = TimingMode.EXACT,
        )
    }

    override suspend fun cancel(id: String): Boolean {
        val existed = id in armedIds()
        center.removePendingNotificationRequestsWithIdentifiers(listOf(id))
        return existed
    }

    override suspend fun armedIds(): Set<String> = suspendCancellableCoroutine { continuation ->
        center.getPendingNotificationRequestsWithCompletionHandler { requests ->
            val list: List<*>? = requests
            val ids = list
                ?.filterIsInstance<UNNotificationRequest>()
                ?.map { it.identifier }
                ?.toSet()
                ?: emptySet()
            continuation.resume(ids)
        }
    }

    private suspend fun add(request: UNNotificationRequest): Boolean =
        suspendCancellableCoroutine { continuation ->
            center.addNotificationRequest(request) { error ->
                continuation.resume(error == null)
            }
        }
}
