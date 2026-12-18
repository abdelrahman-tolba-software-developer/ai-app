package com.bonsai.chat.agent.platform

import com.bonsai.chat.agent.schedule.TimingMode

/**
 * The seam between a Schedule and the two operating systems' time triggers.
 *
 * Declared in common code and bound per platform through [platformScheduler],
 * exactly like [platformIntegrations]. Everything degrades to a value: a
 * platform that cannot arm a trigger returns null rather than throwing, so a
 * Schedule whose trigger could not be armed is reported as such instead of
 * crashing a turn.
 *
 * **The default is inexact.** [arm] defaults to [TimingMode.INEXACT], and the
 * platform reports the [ArmResult.timingMode] it actually used, so no caller has
 * to ask for precision and nothing claims precision it did not get.
 *
 * **No operation here can acquire a permission.** The seam deliberately has no
 * method that requests one, which is what makes "the app never asks for the
 * exact-alarm permission" a property of the seam rather than a rule every call
 * site has to remember. [exactTimingAvailable] only ever asks whether the user
 * already granted it themselves in system settings.
 */
interface PlatformScheduler {

    /**
     * True when the platform reports the exact-timing permission is *already*
     * held because the user granted it in system settings. A query, never a
     * request: no code path in this app may acquire that permission.
     */
    suspend fun exactTimingAvailable(): Boolean

    /**
     * Arms one time trigger for [TriggerRequest.id] at [TriggerRequest.atEpochMs].
     *
     * Returns the mode actually used, or null when the platform refused to arm
     * at all. Re-arming the same id replaces the existing trigger, so calling
     * this twice is safe.
     */
    suspend fun arm(request: TriggerRequest): ArmResult?

    /** Cancels the trigger for [id]. False when there was nothing to cancel. */
    suspend fun cancel(id: String): Boolean

    /**
     * Identifiers the platform currently holds a trigger for.
     *
     * A platform that can enumerate its pending triggers reports them; one that
     * cannot (Android's `AlarmManager` has no such query) reports none, and its
     * re-arming is idempotent instead. Either way the reconciliation path on app
     * start, after a reboot and after a package replace never silently loses a
     * Schedule.
     */
    suspend fun armedIds(): Set<String>
}

/**
 * One trigger to arm.
 *
 * [title] and [body] are carried because iOS delivers the reminder itself: a
 * local notification is registered with its content, and no callback arrives
 * when it fires. Android delivers through a broadcast receiver instead and
 * re-reads the stored Schedule there.
 */
data class TriggerRequest(
    val id: String,
    val atEpochMs: Long,
    /** IANA zone id the instant was computed in, so a calendar trigger can be built from it. */
    val zoneId: String,
    /** What the caller asked for; the platform reports what it actually used. */
    val timing: TimingMode = TimingMode.INEXACT,
    val title: String,
    val body: String,
)

/** What the platform actually did. */
data class ArmResult(
    val id: String,
    val atEpochMs: Long,
    val timingMode: TimingMode,
)

/**
 * What the seam returns on a platform that cannot arm a trigger: no exact
 * timing is reported, nothing arms, and nothing is claimed to be armed.
 */
object AbsentPlatformScheduler : PlatformScheduler {
    override suspend fun exactTimingAvailable(): Boolean = false
    override suspend fun arm(request: TriggerRequest): ArmResult? = null
    override suspend fun cancel(id: String): Boolean = false
    override suspend fun armedIds(): Set<String> = emptySet()
}

/** Platform bindings; both platforms bind the same common interface. */
expect fun platformScheduler(): PlatformScheduler
