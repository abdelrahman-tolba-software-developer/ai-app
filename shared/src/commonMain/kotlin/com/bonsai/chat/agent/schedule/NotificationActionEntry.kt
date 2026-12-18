package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.AgentDecision
import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.platform.NotificationAction

/**
 * What one notification action did.
 *
 * [GateOff] means the assistant is off: the identifier was resolved, the user
 * was shown the reminder, and nothing was resumed. [Unknown] means no stored
 * Schedule has that identifier. [Handled] means the action was applied.
 */
sealed interface NotificationActionOutcome {

    /** The gate was off: the identifier was resolved and nothing was resumed. */
    data object GateOff : NotificationActionOutcome

    /** No stored Schedule has that identifier. */
    data object Unknown : NotificationActionOutcome

    /** The action was applied; [schedule] is the stored state after the action. */
    data class Handled(val schedule: Schedule) : NotificationActionOutcome
}

/**
 * The single entry point that delivers a notification action into the shared
 * layer on both platforms.
 *
 * The spec requires exactly one entry point per platform: an intent extra read
 * in the Android activity, and a delegate callback forwarded through the existing
 * Swift-visible bridge object on iOS. Both forward to this object, which resolves
 * the identifier and applies the action through the gate.
 *
 * **With the assistant off, the same entry point resolves the identifier and
 * resumes nothing.** It shows the reminder — the user is told what they tapped —
 * and takes no agent action. The stored Schedule is neither advanced nor deleted.
 *
 * Nothing here is reached from a background trigger: the platform delivers the
 * action to the foreground app, and the app forwards it here.
 */
class NotificationActionEntry(
    private val service: ScheduleService,
    private val gate: AgentGate,
    private val store: ScheduleStore,
    private val onNotice: (String) -> Unit = {},
) {

    /**
     * Delivers one notification action into the shared layer.
     *
     * [scheduleId] identifies the Schedule the action belongs to. [action] is
     * what the user tapped. The outcome reports what happened: with the gate off
     * it is [NotificationActionOutcome.GateOff], for an unknown identifier it is
     * [NotificationActionOutcome.Unknown], and otherwise it is
     * [NotificationActionOutcome.Handled] with the stored Schedule after the
     * action.
     */
    suspend fun deliver(scheduleId: String, action: NotificationAction): NotificationActionOutcome {
        // Resolve the identifier first: the user is told what they tapped even
        // when the assistant is off.
        val schedule = store.find(scheduleId) ?: return NotificationActionOutcome.Unknown

        // With the gate off, show the reminder and resume nothing.
        if (!gate.isEnabled) {
            onNotice(SchedulePhrases.assistantOffBody())
            return NotificationActionOutcome.GateOff
        }

        // Apply the action through the gate.
        val decision = gate.runSuspending("notification.action") {
            when (action) {
                NotificationAction.RUN_NOW -> service.onTrigger(scheduleId)
                NotificationAction.SNOOZE_10 -> service.snooze(scheduleId, SNOOZE_10_MINUTES)
                NotificationAction.SNOOZE_60 -> service.snooze(scheduleId, SNOOZE_60_MINUTES)
                NotificationAction.DISMISS -> service.dismiss(scheduleId)
            }
        }

        return when (decision) {
            is AgentDecision.Off -> NotificationActionOutcome.GateOff
            is AgentDecision.Ran -> {
                val updated = store.find(scheduleId) ?: schedule
                NotificationActionOutcome.Handled(updated)
            }
        }
    }

    companion object {
        /** The snooze durations the spec fixes: ten minutes and one hour. */
        const val SNOOZE_10_MINUTES: Int = 10
        const val SNOOZE_60_MINUTES: Int = 60
    }
}
