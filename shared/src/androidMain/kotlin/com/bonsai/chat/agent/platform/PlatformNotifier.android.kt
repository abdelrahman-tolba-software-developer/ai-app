package com.bonsai.chat.agent.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.bonsai.chat.agent.schedule.ScheduleActionReceiver
import com.bonsai.chat.platform.AndroidBootstrap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android binding for the notification seam. */
actual fun platformNotifier(): PlatformNotifier = AndroidPlatformNotifier

/**
 * Posts reminders as notifications with actions on one channel.
 *
 * **Actions.** Run now, Snooze 10 min, Snooze 1 hour and Dismiss are attached
 * as notification actions. Tapping one opens the app and delivers the action to
 * the shared layer through [ScheduleActionReceiver].
 *
 * **Authorization.** [requestAuthorization] asks for POST_NOTIFICATIONS on
 * Android 13+. It is called only from a deliberate foreground path — never from
 * a background trigger and never as a side effect of arming.
 *
 * The channel is created on first use rather than at startup, so a user who
 * never arms a reminder never sees a channel in system settings.
 */
object AndroidPlatformNotifier : PlatformNotifier {

    /** The one channel reminders use. */
    const val CHANNEL_ID: String = "bonsai.reminders"

    private const val CHANNEL_NAME = "Reminders · تذكيرات"

    private val context: Context get() = AndroidBootstrap.appContext

    private val manager: NotificationManager?
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    override suspend fun post(id: String, title: String, body: String): Boolean {
        val notificationManager = manager ?: return false
        // The user may have turned notifications off for the app; reporting the
        // refusal is honest, and asking for the permission is not this app's job.
        if (!runCatching { notificationManager.areNotificationsEnabled() }.getOrDefault(false)) {
            return false
        }
        return runCatching {
            ensureChannel(notificationManager)
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .build()
            notificationManager.notify(id.hashCode(), notification)
            true
        }.getOrDefault(false)
    }

    override suspend fun postWithActions(
        id: String,
        title: String,
        body: String,
        actions: List<NotificationAction>,
    ): Boolean {
        val notificationManager = manager ?: return false
        if (!runCatching { notificationManager.areNotificationsEnabled() }.getOrDefault(false)) {
            return false
        }
        return runCatching {
            ensureChannel(notificationManager)
            val builder = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                // Tapping the notification itself opens the app.
                .setContentIntent(openAppIntent(id))

            // Attach each action as a notification action.
            for (action in actions) {
                val actionIntent = actionIntent(id, action)
                builder.addAction(
                    Notification.Action.Builder(
                        null,
                        actionLabel(action),
                        actionIntent,
                    ).build(),
                )
            }

            notificationManager.notify(id.hashCode(), builder.build())
            true
        }.getOrDefault(false)
    }

    override suspend fun cancel(id: String): Boolean {
        val notificationManager = manager ?: return false
        return runCatching {
            notificationManager.cancel(id.hashCode())
            true
        }.getOrDefault(false)
    }

    override suspend fun isAuthorized(): Boolean {
        val notificationManager = manager ?: return false
        return runCatching { notificationManager.areNotificationsEnabled() }.getOrDefault(false)
    }

    override suspend fun requestAuthorization(): Boolean {
        // On Android 13+, POST_NOTIFICATIONS is a runtime permission that only
        // an Activity can request. The Activity installs its launcher in
        // AndroidNotificationPermission; this invokes it on the main thread. The
        // dialog result arrives asynchronously through the launcher callback, so
        // this returns the current state and the caller observes the outcome.
        // It is reached only from a deliberate foreground path, never from a
        // background trigger and never as a side effect of arming.
        val request = AndroidNotificationPermission.requester
        if (request != null) {
            withContext(Dispatchers.Main) { runCatching { request() } }
        }
        return isAuthorized()
    }

    private fun ensureChannel(notificationManager: NotificationManager) {
        if (notificationManager.getNotificationChannel(CHANNEL_ID) != null) return
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun openAppIntent(id: String): PendingIntent? = runCatching {
        val intent = Intent(context, Class.forName("com.bonsai.chat.MainActivity"))
            // SINGLE_TOP pairs with MainActivity's android:launchMode="singleTop":
            // together with CLEAR_TOP they route the tap through onNewIntent on
            // the already-running instance instead of destroying and recreating
            // it, so an in-flight generation, voice session or confirmation card
            // survives the tap. NEW_TASK is required to launch from a
            // non-Activity (notification) context.
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            .putExtra(ScheduleActionReceiver.EXTRA_SCHEDULE_ID, id)
            .putExtra(ScheduleActionReceiver.EXTRA_ACTION, NotificationAction.RUN_NOW.name)
        PendingIntent.getActivity(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }.getOrNull()

    private fun actionIntent(id: String, action: NotificationAction): PendingIntent? = runCatching {
        val intent = Intent(context, ScheduleActionReceiver::class.java)
            .setAction(ScheduleActionReceiver.ACTION_NOTIFICATION)
            .putExtra(ScheduleActionReceiver.EXTRA_SCHEDULE_ID, id)
            .putExtra(ScheduleActionReceiver.EXTRA_ACTION, action.name)
        PendingIntent.getBroadcast(
            context,
            (id + action.name).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }.getOrNull()

    private fun actionLabel(action: NotificationAction): String =
        com.bonsai.chat.agent.schedule.SchedulePhrases.actionLabel(action)
}
