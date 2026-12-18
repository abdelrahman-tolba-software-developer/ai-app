package com.bonsai.chat.agent.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.suspendCancellableCoroutine
import com.bonsai.chat.agent.schedule.SchedulePhrases
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionBadge
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNNotificationAction
import platform.UserNotifications.UNNotificationActionOptionNone
import platform.UserNotifications.UNNotificationCategory
import platform.UserNotifications.UNNotificationCategoryOptionNone
import kotlin.coroutines.resume

/** iOS binding for the notification seam. */
@OptIn(ExperimentalForeignApi::class)
actual fun platformNotifier(): PlatformNotifier = IosPlatformNotifier

/**
 * Posts reminders through `UNUserNotificationCenter`.
 *
 * **Actions.** Run now, Snooze 10 min, Snooze 1 hour and Dismiss are attached
 * as notification actions. Tapping one opens the app and delivers the action to
 * the shared layer through the delegate callback forwarded by [SharedSwiftBridge].
 *
 * **Authorization.** [requestAuthorization] asks for notification permission.
 * It is called only from a deliberate foreground path — never from a background
 * trigger and never as a side effect of arming.
 *
 * A notification with no trigger is delivered immediately, which is what a
 * fired reminder needs. Delivery is still subject to the user's own
 * notification setting: [post] reports whether the centre accepted the
 * request, never whether the user saw it.
 */
@OptIn(ExperimentalForeignApi::class)
object IosPlatformNotifier : PlatformNotifier {

    /** The category identifier for reminder notifications with actions. */
    private const val REMINDER_CATEGORY = "bonsai.reminder"

    private val center: UNUserNotificationCenter
        get() = UNUserNotificationCenter.currentNotificationCenter()

    init {
        // Register the notification category with its actions once.
        registerCategories()
    }

    override suspend fun post(id: String, title: String, body: String): Boolean {
        val content = UNMutableNotificationContent().apply {
            setTitle(title)
            setBody(body)
        }
        val request = UNNotificationRequest.requestWithIdentifier(id, content, null)
        return suspendCancellableCoroutine { continuation ->
            center.addNotificationRequest(request) { error ->
                continuation.resume(error == null)
            }
        }
    }

    override suspend fun postWithActions(
        id: String,
        title: String,
        body: String,
        actions: List<NotificationAction>,
    ): Boolean {
        val content = UNMutableNotificationContent().apply {
            setTitle(title)
            setBody(body)
            setCategoryIdentifier(REMINDER_CATEGORY)
            // Store the schedule id in the user info so the delegate can
            // deliver it back to the shared layer.
            setUserInfo(mapOf("scheduleId" to id))
        }
        val request = UNNotificationRequest.requestWithIdentifier(id, content, null)
        return suspendCancellableCoroutine { continuation ->
            center.addNotificationRequest(request) { error ->
                continuation.resume(error == null)
            }
        }
    }

    override suspend fun cancel(id: String): Boolean {
        val identifiers = listOf(id)
        center.removePendingNotificationRequestsWithIdentifiers(identifiers)
        center.removeDeliveredNotificationsWithIdentifiers(identifiers)
        return true
    }

    override suspend fun isAuthorized(): Boolean = suspendCancellableCoroutine { continuation ->
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val authorized = settings?.authorizationStatus == 2L // UNAuthorizationStatusAuthorized
            continuation.resume(authorized)
        }
    }

    override suspend fun requestAuthorization(): Boolean = suspendCancellableCoroutine { continuation ->
        center.requestAuthorizationWithOptions(
            UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge,
        ) { granted, _ ->
            continuation.resume(granted)
        }
    }

    private fun registerCategories() {
        val runNow = UNNotificationAction.actionWithIdentifier(
            identifier = "RUN_NOW",
            title = SchedulePhrases.actionLabel(NotificationAction.RUN_NOW),
            options = UNNotificationActionOptionNone,
        )
        val snooze10 = UNNotificationAction.actionWithIdentifier(
            identifier = "SNOOZE_10",
            title = SchedulePhrases.actionLabel(NotificationAction.SNOOZE_10),
            options = UNNotificationActionOptionNone,
        )
        val snooze60 = UNNotificationAction.actionWithIdentifier(
            identifier = "SNOOZE_60",
            title = SchedulePhrases.actionLabel(NotificationAction.SNOOZE_60),
            options = UNNotificationActionOptionNone,
        )
        val dismiss = UNNotificationAction.actionWithIdentifier(
            identifier = "DISMISS",
            title = SchedulePhrases.actionLabel(NotificationAction.DISMISS),
            options = UNNotificationActionOptionNone,
        )
        val category = UNNotificationCategory.categoryWithIdentifier(
            identifier = REMINDER_CATEGORY,
            actions = listOf(runNow, snooze10, snooze60, dismiss),
            intentIdentifiers = emptyList<String>(),
            options = UNNotificationCategoryOptionNone,
        )
        center.setNotificationCategories(setOf(category))
    }
}
