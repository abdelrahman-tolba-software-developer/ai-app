package com.bonsai.chat.ui.actionlog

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.briefing.ActionLogDay
import com.bonsai.chat.briefing.ActionLogEntry
import com.bonsai.chat.briefing.buildActionLog
import com.bonsai.chat.ui.common.IconTap
import com.bonsai.chat.ui.common.ScreenPadding
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.StatusColors
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular

/**
 * The action log (spec § Inspection): the append-only history of attempted
 * actions and their outcomes, grouped by day, each line an honest outcome
 * phrase.
 *
 * It is reached only from the Assistant section of Settings, and only while the
 * assistant switch is on, so it never shows a store the gate has not been asked
 * to build. The log is derived from persisted plans — every settled step becomes
 * one entry — through the pure [buildActionLog] function, so the honesty
 * invariant is structural: an unverifiable hand-off can never appear as a
 * completed effect because [com.bonsai.chat.agent.stepSentence] never produces
 * one for [StepOutcome.UNVERIFIABLE] or [StepOutcome.LAUNCHED].
 *
 * Settings chrome is English throughout this app; the outcome sentences are
 * generated in English. The user's own plan objective (shown as context) renders
 * in its own language and direction via [TextDirection.Content].
 */
@Composable
fun ActionLogScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val settings = remember { AppGraph.settings() }

    // The plan store is lazy and gated: reading it lists a directory, so it is
    // touched only while the assistant is on.
    val plans = remember(settings.agentEnabled) {
        if (settings.agentEnabled) AppGraph.planStore.all() else emptyList()
    }
    val log = remember(plans) { buildActionLog(plans) }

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
                Text("Action log", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Everything the assistant attempted, grouped by day. " +
                        "Each line says what actually happened — never more.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }

        if (log.isEmpty()) {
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
                    Text(
                        "Nothing recorded yet",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        "When the assistant runs a plan, each step's outcome appears here. " +
                            "An action that was opened but cannot be read back says so plainly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }

        for (day in log) {
            DaySection(day, status)
        }

        Spacer(Modifier.height(Spacing.sm))
    }
}

@Composable
private fun DaySection(day: ActionLogDay, status: StatusColors) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            day.dayLabel,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = scheme.onSurface,
        )
        Surface(
            color = scheme.surfaceContainerLowest,
            shape = Shapes.section,
            border = BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(Spacing.md)) {
                day.entries.forEachIndexed { index, entry ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = scheme.outlineVariant,
                            modifier = Modifier.padding(vertical = Spacing.sm),
                        )
                    }
                    LogEntryRow(entry, status)
                }
            }
        }
    }
}

@Composable
private fun LogEntryRow(entry: ActionLogEntry, status: StatusColors) {
    val scheme = MaterialTheme.colorScheme
    val outcomeColor = when (entry.outcome) {
        StepOutcome.VERIFIED -> status.success
        StepOutcome.COMPLETED -> status.success
        StepOutcome.LAUNCHED, StepOutcome.UNVERIFIABLE -> status.warning
        StepOutcome.FAILED -> scheme.error
        StepOutcome.UNKNOWN -> status.warning
        StepOutcome.SKIPPED -> scheme.onSurfaceVariant
        StepOutcome.PREPARED -> scheme.onSurfaceVariant
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                entry.toolLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                entry.outcome.name.lowercase().replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = outcomeColor,
            )
        }
        Text(
            entry.sentence,
            // The sentence is generated from the step record; it may contain the
            // user's own text (a destination, a contact name) which could be Arabic.
            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
            color = scheme.onSurfaceVariant,
        )
    }
}
