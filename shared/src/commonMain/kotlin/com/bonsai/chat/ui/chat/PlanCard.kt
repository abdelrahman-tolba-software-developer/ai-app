package com.bonsai.chat.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.agent.ResponseLanguage
import com.bonsai.chat.agent.StepOutcome
import com.bonsai.chat.agent.memory.MemoryText
import com.bonsai.chat.agent.plan.Plan
import com.bonsai.chat.agent.plan.PlanPhrases
import com.bonsai.chat.agent.plan.PlanStatus
import com.bonsai.chat.agent.plan.PlanStep
import com.bonsai.chat.agent.plan.StepPhase
import com.bonsai.chat.agent.stepChipLabel
import com.bonsai.chat.agent.stepSentence
import com.bonsai.chat.chat.ToolStepOutcome
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.theme.LumiType
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.StatusColors
import com.bonsai.chat.ui.theme.statusColors

/**
 * The Plan card: one ordered workflow the user can watch, showing every step's
 * phase, its honest outcome and the sentence that goes with it (ticket 16).
 *
 * It is dumb in the same way [ConfirmationCard] is: it renders the [Plan] it is
 * handed and reports a Cancel tap through [onCancel]. All the plan logic lives
 * behind the orchestrator, so this composable can never dispatch, settle, cancel
 * or narrate a step by itself.
 *
 * The honesty rules the whole spec turns on are enforced here by *reusing* the
 * step-strip vocabulary rather than inventing a prettier one:
 *
 *  - each step's glyph is [StepGlyph] over the step's outcome, so a hand-off
 *    (LAUNCHED / UNVERIFIABLE) never wears the green check reserved for VERIFIED,
 *    and a declined or skipped step never looks like a failure;
 *  - each step's sentence is the same pure [stepSentence] the single-tool turn
 *    and the report use — never model prose, so an unverifiable step can no more
 *    claim completion here than anywhere else;
 *  - the report shown once the plan is terminal is [PlanPhrases.planReport],
 *    generated from the persisted records. There is no summarising model turn
 *    behind this card.
 *
 * The status badge reads [Plan.status], the pure function of the steps and the
 * two flags, so a plan whose steps all launched and none verified still shows
 * "Completed" while every step's own line says it was opened but unverifiable.
 */
@Composable
fun PlanCard(
    plan: Plan,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val language = if (MemoryText.looksArabic(plan.objective)) {
        ResponseLanguage.ARABIC
    } else {
        ResponseLanguage.ENGLISH
    }
    val planStatus = plan.status
    val terminal = planStatus == PlanStatus.COMPLETED ||
        planStatus == PlanStatus.FAILED ||
        planStatus == PlanStatus.CANCELLED

    Surface(
        color = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
        shape = Shapes.card,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            // Heading + a scannable status badge.
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    PlanPhrases.cardHeading(language),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Tag(
                    text = PlanPhrases.statusLabel(planStatus, language),
                    container = statusContainerFor(planStatus, scheme, status),
                    contentColor = statusContentFor(planStatus, scheme, status),
                )
            }

            // The objective the user asked for, in their own words.
            Text(
                plan.objective,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
            )

            Text(
                PlanPhrases.stepsHeader(language),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )

            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                plan.steps.forEachIndexed { index, step ->
                    PlanStepRow(index, step, language)
                }
            }

            // Once the plan is terminal, show the report generated from records.
            if (terminal) {
                Text(
                    PlanPhrases.reportHeader(language),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
                Text(
                    PlanPhrases.planReport(plan, language),
                    style = LumiType.monoSm,
                    color = scheme.onSurface,
                )
            } else {
                // Still live: the user may stop it. Cancelling abandons every
                // pending step and leaves settled work untouched.
                OutlinedButton(
                    onClick = onCancel,
                    shape = Shapes.chip,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) {
                    Text(
                        PlanPhrases.cancelLabel(language),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanStepRow(index: Int, step: PlanStep, language: ResponseLanguage) {
    val scheme = MaterialTheme.colorScheme
    val glyph = planStepGlyph(step)
    Row(
        // One accessibility node per step: glyph, label, phase word and the
        // honest sentence are read together, never split.
        Modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.Top,
    ) {
        StepGlyph(
            glyph,
            Modifier.padding(top = if (glyph == ToolStepOutcome.RUNNING) 3.dp else 2.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                "${index + 1}. ${stepChipLabel(step.toolName, language)}",
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
            )
            Text(
                PlanPhrases.phaseLabel(step.phase, language),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
            // The honest sentence for what is actually known about this step. A
            // step that never settled reports SKIPPED, so the card never implies
            // a step ran when it did not.
            Text(
                stepSentence(
                    step.toolName,
                    step.outcome ?: StepOutcome.SKIPPED,
                    step.failure,
                    language,
                ),
                style = LumiType.monoSm,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The step-strip glyph for one plan step, so a plan step and a single-tool step
 * wear the exact same honest vocabulary. Lifecycle phases map to their
 * lifecycle-only glyphs (running, awaiting the user, prepared, skipped); a
 * settled step maps from its recorded [StepOutcome] one-to-one, and the green
 * check stays reserved for VERIFIED.
 */
private fun planStepGlyph(step: PlanStep): ToolStepOutcome = when (step.phase) {
    StepPhase.DISPATCHED -> ToolStepOutcome.RUNNING
    StepPhase.AWAITING_GRANT -> ToolStepOutcome.AWAITING_USER
    StepPhase.PENDING -> ToolStepOutcome.PREPARED
    StepPhase.ABANDONED -> ToolStepOutcome.SKIPPED
    StepPhase.SETTLED -> when (step.outcome) {
        StepOutcome.VERIFIED -> ToolStepOutcome.VERIFIED
        StepOutcome.COMPLETED -> ToolStepOutcome.COMPLETED
        StepOutcome.LAUNCHED -> ToolStepOutcome.LAUNCHED
        StepOutcome.UNVERIFIABLE -> ToolStepOutcome.UNVERIFIABLE
        StepOutcome.PREPARED -> ToolStepOutcome.PREPARED
        StepOutcome.FAILED -> ToolStepOutcome.FAILED
        StepOutcome.UNKNOWN -> ToolStepOutcome.UNKNOWN
        StepOutcome.SKIPPED, null -> ToolStepOutcome.SKIPPED
    }
}

/**
 * The badge background per plan status. Colour is reserved for task state the
 * same way the step strip reserves it: green only for a completed plan, the
 * error tokens only for a failed one, the warning tokens for a plan parked on the
 * user, and neutral surface for pending or cancelled — so a cancelled plan never
 * reads as a success and a waiting one never reads as a failure.
 */
private fun statusContainerFor(status: PlanStatus, scheme: ColorScheme, tokens: StatusColors): Color =
    when (status) {
        PlanStatus.COMPLETED -> tokens.successContainer
        PlanStatus.FAILED -> scheme.errorContainer
        PlanStatus.WAITING_FOR_USER -> tokens.warningContainer
        PlanStatus.RUNNING -> scheme.primaryContainer
        PlanStatus.PENDING, PlanStatus.CANCELLED -> scheme.surfaceContainerHigh
    }

/** The badge foreground that pairs with [statusContainerFor]. */
private fun statusContentFor(status: PlanStatus, scheme: ColorScheme, tokens: StatusColors): Color =
    when (status) {
        PlanStatus.COMPLETED -> tokens.onSuccessContainer
        PlanStatus.FAILED -> scheme.onErrorContainer
        PlanStatus.WAITING_FOR_USER -> tokens.onWarningContainer
        PlanStatus.RUNNING -> scheme.onPrimaryContainer
        PlanStatus.PENDING, PlanStatus.CANCELLED -> scheme.onSurfaceVariant
    }

