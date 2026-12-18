package com.bonsai.chat.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.agent.grants.ConfirmationDecision
import com.bonsai.chat.agent.grants.GrantPhrases
import com.bonsai.chat.agent.grants.PendingConfirmation
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.pressScale
import com.bonsai.chat.ui.common.rememberPressSource
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.ShieldLockIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.statusColors

/**
 * The confirmation card the assistant shows before an externally visible action
 * runs (ADR 0001, ADR 0005).
 *
 * It carries the **resolved** arguments — the recipient, the number, the message
 * text verbatim, the destination — never placeholders, because the user is
 * approving a concrete action rather than a paraphrase. It offers exactly the
 * three decisions the model can never make on the user's behalf: Approve once,
 * Approve always and Deny. Every sentence comes from [GrantPhrases] in the
 * language the user wrote the turn in, so the ask reads in their own words.
 *
 * The card is dumb: it renders [pending] and reports a tap through [onDecide].
 * All Grant logic lives behind the controller and the authorizer, so this
 * composable can never create, extend or spend an authorisation by itself.
 */
@Composable
fun ConfirmationCard(
    pending: PendingConfirmation,
    onDecide: (ConfirmationDecision) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val language = pending.language
    val onceSource = rememberPressSource()
    val alwaysSource = rememberPressSource()
    val denySource = rememberPressSource()

    Surface(
        color = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
        shape = Shapes.card,
        // A warning-toned edge, not an error one: this is a deliberate ask the
        // user must answer, not a failure. It reserves colour for task state the
        // same way the step chips do.
        border = BorderStroke(1.dp, status.warning),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                ShieldLockIcon(size = 20.dp, tint = status.warning)
                Text(
                    GrantPhrases.cardHeading(language),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                // A scannable gate badge: warning-container is reserved for task
                // state, so this — plus the warning edge — is what stops the card
                // from reading as an ordinary assistant bubble.
                Tag(
                    text = GrantPhrases.needsApproval(language),
                    container = status.warningContainer,
                    contentColor = status.onWarningContainer,
                )
            }

            Text(
                GrantPhrases.cardExplainer(language),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )

            // The technical tool id, small, so two different actions are tellable
            // apart even when their resolved fields look alike.
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    GrantPhrases.actionLabel(language),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
                Text(
                    pending.toolName,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurface,
                    fontWeight = FontWeight.Medium,
                )
            }

            // The resolved arguments — the heart of the card. Each is set in its
            // own inset panel so the concrete value the step will use is
            // unmistakable against the card and never blends into body copy.
            if (pending.fields.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    pending.fields.forEach { field ->
                        Surface(
                            color = scheme.surfaceContainerLowest,
                            contentColor = scheme.onSurface,
                            shape = Shapes.chip,
                            border = BorderStroke(1.dp, scheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    field.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                )
                                Text(
                                    field.value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = scheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }

            // Three clear, honest choices, none buried. Approve once is the
            // recommended default (filled); Approve always is the larger,
            // standing commitment (outlined); Deny is the safe exit and stays a
            // full-height, equal-footprint button rather than a footnote link.
            Button(
                onClick = { onDecide(ConfirmationDecision.APPROVE_ONCE) },
                interactionSource = onceSource,
                shape = Shapes.chip,
                modifier = Modifier.fillMaxWidth().height(48.dp).pressScale(onceSource),
            ) {
                Text(GrantPhrases.approveOnce(language), style = MaterialTheme.typography.labelLarge)
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                OutlinedButton(
                    onClick = { onDecide(ConfirmationDecision.APPROVE_ALWAYS) },
                    interactionSource = alwaysSource,
                    shape = Shapes.chip,
                    modifier = Modifier.weight(1f).height(44.dp).pressScale(alwaysSource),
                ) {
                    Text(GrantPhrases.approveAlways(language), style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = { onDecide(ConfirmationDecision.DENY) },
                    interactionSource = denySource,
                    shape = Shapes.chip,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.error),
                    border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier.weight(1f).height(44.dp).pressScale(denySource),
                ) {
                    Text(
                        GrantPhrases.deny(language),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Text(
                GrantPhrases.standingFootnote(language),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}
