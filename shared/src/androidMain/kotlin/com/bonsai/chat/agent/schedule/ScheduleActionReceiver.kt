package com.bonsai.chat.agent.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bonsai.chat.agent.platform.NotificationAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles a notification action while the app is closed.
 *
 * The work is bounded: a broadcast receiver has a few seconds before the system
 * considers it finished, so the pass runs in a coroutine with a hard timeout and
 * `goAsync()` is always completed. Nothing here starts an Activity, a foreground
 * service or the model — the action is delivered to the shared layer through
 * [NotificationActionEntry].
 *
 * The Schedule is re-read from disk rather than carried in the intent, so an
 * action that arrives after the user cancelled the reminder finds nothing to do.
 */
class ScheduleActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_NOTIFICATION) return
        val id = intent.getStringExtra(EXTRA_SCHEDULE_ID) ?: return
        val actionName = intent.getStringExtra(EXTRA_ACTION) ?: return
        val action = runCatching { NotificationAction.valueOf(actionName) }.getOrNull() ?: return

        val appContext = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                withTimeoutOrNull(WORK_TIMEOUT_MS) {
                    runCatching {
                        val entry = ScheduleBackground.notificationActionEntry(appContext)
                        entry.deliver(id, action)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** The action the notification's `PendingIntent` carries. */
        const val ACTION_NOTIFICATION: String = "com.bonsai.chat.schedule.NOTIFICATION_ACTION"

        /** The Schedule identifier the notification carries. */
        const val EXTRA_SCHEDULE_ID: String = "com.bonsai.chat.schedule.EXTRA_ID"

        /** The [NotificationAction] name the notification carries. */
        const val EXTRA_ACTION: String = "com.bonsai.chat.schedule.EXTRA_ACTION"

        /** Well inside the broadcast receiver's own deadline. */
        private const val WORK_TIMEOUT_MS = 8_000L
    }
}
