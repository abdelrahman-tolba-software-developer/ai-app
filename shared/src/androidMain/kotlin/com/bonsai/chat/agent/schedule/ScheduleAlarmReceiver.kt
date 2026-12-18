package com.bonsai.chat.agent.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles one reminder trigger while the app is closed.
 *
 * The work is bounded: a broadcast receiver has a few seconds before the system
 * considers it finished, so the pass runs in a coroutine with a hard timeout and
 * `goAsync()` is always completed. Nothing here starts an Activity, a
 * foreground service or the model — the reminder is a notification and a file
 * write.
 *
 * The Schedule is re-read from disk rather than carried in the intent, so a
 * trigger that arrives after the user cancelled the reminder finds nothing to
 * do.
 */
class ScheduleAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_SCHEDULE_ID) ?: return
        val appContext = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                withTimeoutOrNull(WORK_TIMEOUT_MS) {
                    runCatching { ScheduleBackground.service(appContext).onTrigger(id) }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** The action the alarm's `PendingIntent` carries. */
        const val ACTION_FIRE: String = "com.bonsai.chat.schedule.FIRE"

        /** The Schedule identifier the alarm carries. */
        const val EXTRA_SCHEDULE_ID: String = "com.bonsai.chat.schedule.EXTRA_ID"

        /** Well inside the broadcast receiver's own deadline. */
        private const val WORK_TIMEOUT_MS = 8_000L
    }
}
