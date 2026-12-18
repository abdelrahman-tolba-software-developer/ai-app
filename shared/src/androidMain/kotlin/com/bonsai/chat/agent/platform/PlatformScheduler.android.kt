package com.bonsai.chat.agent.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.bonsai.chat.agent.schedule.ScheduleAlarmReceiver
import com.bonsai.chat.agent.schedule.TimingMode
import com.bonsai.chat.platform.AndroidBootstrap

/** Android binding for the schedule seam: `AlarmManager`, no WorkManager. */
actual fun platformScheduler(): PlatformScheduler = AndroidPlatformScheduler

/**
 * Arms reminders with `AlarmManager`.
 *
 * **Inexact by default.** The trigger is armed with `setAndAllowWhileIdle`,
 * which the platform is free to batch into its allow-while-idle window — that
 * is the fifteen-minute tolerance the app discloses, and it is the mode the
 * [ArmResult] reports.
 *
 * **Exact only when already granted.** `setExactAndAllowWhileIdle` is used only
 * when [exactTimingAvailable] reports that the user already granted the
 * exact-alarm permission in system settings. Nothing here requests that
 * permission: there is no `ACTION_REQUEST_SCHEDULE_EXACT_ALARM` intent, no
 * `requestPermissions` call and no settings redirect. Below API 31 the
 * permission does not exist, so the answer is simply "not available" and the
 * trigger is inexact.
 *
 * Re-arming the same Schedule replaces the existing alarm rather than adding a
 * second one, because the `PendingIntent` request code is derived from the
 * Schedule id and the flags update the existing intent.
 */
object AndroidPlatformScheduler : PlatformScheduler {

    private val context: Context get() = AndroidBootstrap.appContext

    private val alarmManager: AlarmManager?
        get() = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    override suspend fun exactTimingAvailable(): Boolean {
        // A query, never a request: this reads a permission the user granted
        // themselves and never starts a flow that could grant it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val manager = alarmManager ?: return false
        return runCatching { manager.canScheduleExactAlarms() }.getOrDefault(false)
    }

    override suspend fun arm(request: TriggerRequest): ArmResult? {
        val manager = alarmManager ?: return null
        val pending = pendingIntent(request.id) ?: return null
        val exact = exactTimingAvailable()
        val armed = runCatching {
            if (exact) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, request.atEpochMs, pending)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, request.atEpochMs, pending)
            }
            true
        }.getOrDefault(false)
        if (!armed) return null
        return ArmResult(
            id = request.id,
            atEpochMs = request.atEpochMs,
            timingMode = if (exact) TimingMode.EXACT else TimingMode.INEXACT,
        )
    }

    override suspend fun cancel(id: String): Boolean {
        val manager = alarmManager ?: return false
        val pending = pendingIntent(id) ?: return false
        return runCatching {
            manager.cancel(pending)
            pending.cancel()
            true
        }.getOrDefault(false)
    }

    /**
     * Always empty: `AlarmManager` exposes no query for the alarms it holds, so
     * this platform cannot enumerate them. Reconciliation is idempotent instead
     * — re-arming a Schedule whose alarm already exists replaces it.
     */
    override suspend fun armedIds(): Set<String> = emptySet()

    private fun pendingIntent(id: String): PendingIntent? = runCatching {
        val intent = Intent(context, ScheduleAlarmReceiver::class.java)
            .setAction(ScheduleAlarmReceiver.ACTION_FIRE)
            .putExtra(ScheduleAlarmReceiver.EXTRA_SCHEDULE_ID, id)
        PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }.getOrNull()
}
