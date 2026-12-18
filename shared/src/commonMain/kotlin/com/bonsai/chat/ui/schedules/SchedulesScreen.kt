package com.bonsai.chat.ui.schedules

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.agent.schedule.Schedule
import com.bonsai.chat.agent.schedule.ScheduleMode
import com.bonsai.chat.agent.schedule.ScheduleState
import com.bonsai.chat.ui.common.IconTap
import com.bonsai.chat.ui.common.ScreenPadding
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.clockLabel
import com.bonsai.chat.ui.common.dayLabel
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular
import kotlinx.coroutines.launch

/**
 * The schedules screen (spec § Inspection): every Schedule the assistant holds,
 * with its mode, next fire time and state, plus a cancel action.
 *
 * It is reached only from the Assistant section of Settings, and only while the
 * assistant switch is on, so it never shows a store the gate has not been asked
 * to build. The schedule store is a plain in-memory index with no observable
 * flow, so the list is snapshotted into a `revision`-keyed `remember` and the
 * counter is bumped after a cancel — the row's state flips on the very next
 * composition.
 *
 * Settings chrome is English throughout this app; the schedule title is the
 * user's own stored content and renders in its own language and direction via
 * [TextDirection.Content].
 */
@Composable
fun SchedulesScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val scope = rememberCoroutineScope()
    val settings = remember { AppGraph.settings() }

    var revision by remember { mutableIntStateOf(0) }
    val schedules = remember(revision, settings.agentEnabled) {
        if (settings.agentEnabled) AppGraph.scheduleStore.all() else emptyList()
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        // ---- header ----------------------------------------------------------
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            IconTap(onClick = onBack) { ChevronIcon(size = 22.dp) }
            Column(Modifier.weight(1f)) {
                Text("Schedules", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Every reminder and automation the assistant has armed. " +
                        "Cancelling here is immediate and never deletes the record.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }

        if (schedules.isEmpty()) {
            Surface(
                color = scheme.surfaceContainerLowest,
                shape = Shapes.section,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Text("No schedules", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Ask the assistant to remind you of something and it will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            // Active schedules first, then the rest.
            val active = schedules.filter { it.state == ScheduleState.ACTIVE || it.state == ScheduleState.SNOOZED }
            val inactive = schedules.filterNot { it.state == ScheduleState.ACTIVE || it.state == ScheduleState.SNOOZED }

            Surface(
                color = scheme.surfaceContainerLowest,
                shape = Shapes.section,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(Spacing.md)) {
                    active.forEachIndexed { index, schedule ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = scheme.outlineVariant,
                                modifier = Modifier.padding(vertical = Spacing.sm),
                            )
                        }
                        ScheduleRow(schedule, status) {
                            scope.launch {
                                AppGraph.scheduleService.cancel(schedule.id)
                                revision++
                            }
                        }
                    }
                    if (inactive.isNotEmpty() && active.isNotEmpty()) {
                        HorizontalDivider(
                            color = scheme.outlineVariant,
                            modifier = Modifier.padding(vertical = Spacing.sm),
                        )
                    }
                    inactive.forEachIndexed { index, schedule ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = scheme.outlineVariant,
                                modifier = Modifier.padding(vertical = Spacing.sm),
                            )
                        }
                        ScheduleRow(schedule, status, onCancel = null)
                    }
                }
            }
        }

        Spacer(Modifier.height(Spacing.sm))
    }
}

@Composable
private fun ScheduleRow(
    schedule: Schedule,
    status: com.bonsai.chat.ui.theme.StatusColors,
    onCancel: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    val modeLabel = if (schedule.mode == ScheduleMode.AUTOMATION) "Automation" else "Reminder"
    val stateLabel = when (schedule.state) {
        ScheduleState.ACTIVE -> "Active"
        ScheduleState.SNOOZED -> "Snoozed"
        ScheduleState.COMPLETED -> "Completed"
        ScheduleState.CANCELLED -> "Cancelled"
        ScheduleState.MISSED -> "Missed"
    }
    val stateColor = when (schedule.state) {
        ScheduleState.ACTIVE -> status.successContainer
        ScheduleState.SNOOZED -> status.warningContainer
        ScheduleState.COMPLETED -> scheme.surfaceVariant
        ScheduleState.CANCELLED -> scheme.surfaceVariant
        ScheduleState.MISSED -> status.warningContainer
    }
    val stateContentColor = when (schedule.state) {
        ScheduleState.ACTIVE -> status.onSuccessContainer
        ScheduleState.SNOOZED -> status.onWarningContainer
        ScheduleState.COMPLETED -> scheme.onSurfaceVariant
        ScheduleState.CANCELLED -> scheme.onSurfaceVariant
        ScheduleState.MISSED -> status.onWarningContainer
    }
    val fireTime = if (schedule.nextFireAtMs > 0) {
        "${dayLabel(schedule.nextFireAtMs)} · ${clockLabel(schedule.nextFireAtMs)}"
    } else {
        "No next fire"
    }

    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                schedule.title.ifBlank { modeLabel },
                style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Tag(
                text = stateLabel,
                container = stateColor,
                contentColor = stateContentColor,
            )
        }
        Text(
            "$modeLabel · $fireTime",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = scheme.onSurfaceVariant,
        )
        if (onCancel != null) {
            TextButton(
                onClick = onCancel,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Text("Cancel", fontWeight = FontWeight.Medium)
            }
        }
    }
}
