package com.bonsai.chat.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.agent.grants.Grant
import com.bonsai.chat.agent.grants.GrantLanguage
import com.bonsai.chat.agent.grants.GrantPhrases
import com.bonsai.chat.platform.currentTimeMillis
import com.bonsai.chat.ui.common.SectionCard
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.dayLabel
import com.bonsai.chat.ui.theme.ShieldLockIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular

/**
 * The permissions screen (ADR 0005): every Grant the assistant holds, with its
 * tool, scope, mode, creation and expiry, and a Revoke action that takes effect
 * immediately.
 *
 * This is the only place a user meets the Grant concept outside the confirmation
 * card, so it carries the whole explanation in its subtitle. It reads the user's
 * own approvals and lets them withdraw one — neither is an agent action, so it
 * is available whether or not the assistant switch is on: revoking a Grant is a
 * user right, not something the gate can hold hostage.
 *
 * [com.bonsai.chat.agent.grants.GrantStore] has no observable flow — it is a
 * plain in-memory index over one file — so the list is snapshotted into a
 * `revision`-keyed `remember` and the counter is bumped after a revoke. The row's
 * status flips to "Revoked" on the very next composition, which is the immediate
 * effect made visible.
 *
 * Settings chrome is English throughout this app, so the section renders in
 * [GrantLanguage.ENGLISH]; the Arabic column of every phrase still exists and is
 * pinned by the parity test, and is what the in-chat card uses when the user
 * writes in Arabic.
 */
@Composable
fun PermissionsSection(modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val store = AppGraph.grantStore
    val language = GrantLanguage.ENGLISH

    var revision by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    val grants = remember(revision) { store.all() }
    val quarantined = remember(revision) { store.quarantined() }
    val now = remember(revision) { currentTimeMillis() }

    // Quarantined files from the plan and schedule stores also surface here: a
    // corrupt store file is quarantined rather than deleted and the user sees it
    // as a needs-attention row regardless of which store it came from.
    val settings = remember(revision) { AppGraph.settings() }
    val planQuarantined = remember(revision, settings.agentEnabled) {
        if (settings.agentEnabled) AppGraph.planStore.quarantined() else emptyList()
    }
    val scheduleQuarantined = remember(revision, settings.agentEnabled) {
        if (settings.agentEnabled) AppGraph.scheduleStore.quarantined() else emptyList()
    }
    val hasQuarantine = quarantined != null || planQuarantined.isNotEmpty() || scheduleQuarantined.isNotEmpty()

    // Partition the snapshot: approvals still in force lead, and revoked /
    // used-once / expired ones fall into a de-emphasised history group, so the
    // user sees at a glance what the assistant can still do on their behalf.
    val activeGrants = grants.filter { it.isActive(now) }
    val inactiveGrants = grants.filterNot { it.isActive(now) }

    // One revoke path shared by every row. Revocation lands in the store's index
    // before revoke() returns, so bumping the revision re-reads a list that
    // already reflects it: the row flips to "Revoked" and drops into the history
    // group on the very next composition — the immediate effect made visible.
    val revoke: (Grant) -> Unit = { grant ->
        if (store.revoke(grant.id)) {
            notice = GrantPhrases.revokedNotice(language)
        }
        revision++
    }

    SectionCard(
        title = GrantPhrases.permissionsTitle(language),
        subtitle = GrantPhrases.permissionsSubtitle(language),
        modifier = modifier,
    ) {
        if (hasQuarantine) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                ShieldLockIcon(size = 18.dp, tint = status.warning)
                Text(
                    GrantPhrases.needsAttention(language),
                    style = MaterialTheme.typography.bodySmall,
                    color = status.warning,
                    modifier = Modifier.weight(1f),
                )
            }
            // Name each quarantined file so the user knows what needs attention.
            val allQuarantined = buildList {
                quarantined?.let { add(it) }
                addAll(planQuarantined)
                addAll(scheduleQuarantined)
            }
            if (allQuarantined.size > 1) {
                Text(
                    "${allQuarantined.size} files quarantined (not deleted)",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = scheme.outlineVariant)
        }

        notice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.primary)
        }

        when {
            // No approvals ever recorded: explain what the assistant does instead
            // of leaving a bare "none" line.
            grants.isEmpty() -> EmptyGrants(GrantPhrases.noGrants(language))
            // History exists but nothing is live: say so plainly, then show the
            // history group below.
            activeGrants.isEmpty() -> EmptyGrants(GrantPhrases.nothingInForce(language))
            else -> {
                // Only label the in-force group when a history group follows it;
                // a lone group needs no heading.
                if (inactiveGrants.isNotEmpty()) {
                    GroupHeader(GrantPhrases.inForceHeader(language), activeGrants.size)
                }
                GrantList(activeGrants, language, now, revoke)
            }
        }

        if (inactiveGrants.isNotEmpty()) {
            GroupHeader(GrantPhrases.noLongerActiveHeader(language), inactiveGrants.size)
            GrantList(inactiveGrants, language, now, revoke)
        }
    }
}

/** A divided run of Grant rows sharing one revoke path. */
@Composable
private fun GrantList(
    grants: List<Grant>,
    language: GrantLanguage,
    now: Long,
    onRevoke: (Grant) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    grants.forEachIndexed { index, grant ->
        if (index > 0) HorizontalDivider(color = scheme.outlineVariant)
        GrantRow(
            grant = grant,
            language = language,
            now = now,
            onRevoke = { onRevoke(grant) },
        )
    }
}

/** A small group heading with a tabular count, used only when a group is split. */
@Composable
private fun GroupHeader(text: String, count: Int) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(top = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = scheme.primary,
            modifier = Modifier.weight(1f),
        )
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = scheme.onSurfaceVariant,
        )
    }
}

/**
 * The self-explaining empty state: a shield glyph plus the sentence that tells
 * the user *why* it is empty and what the assistant will do next, rather than a
 * bare "no approvals held".
 */
@Composable
private fun EmptyGrants(message: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        ShieldLockIcon(size = 20.dp, tint = scheme.onSurfaceVariant)
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}


@Composable
private fun GrantRow(
    grant: Grant,
    language: GrantLanguage,
    now: Long,
    onRevoke: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val active = grant.isActive(now)
    val scopeLine = grant.scope?.let {
        "${GrantPhrases.scopeKindLabel(it.kind, language)}: ${it.value}"
    } ?: GrantPhrases.scopeAny(language)

    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                grant.toolName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Tag(
                text = GrantPhrases.statusLabel(grant, language, now),
                container = if (active) status.successContainer else scheme.surfaceVariant,
                contentColor = if (active) status.onSuccessContainer else scheme.onSurfaceVariant,
            )
        }
        Text(
            "${GrantPhrases.modeLabel(grant.mode, language)} · $scopeLine · " +
                GrantPhrases.sourceLabel(grant.source, language),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        Text(
            "Created ${dayLabel(grant.createdAtMs)} · ${GrantPhrases.expiryLabel(grant, language, now)}",
            // tabular-nums: a row of dates and day counts that must not reflow.
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = scheme.onSurfaceVariant,
        )
        if (active) {
            TextButton(
                onClick = onRevoke,
                colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Text(GrantPhrases.revoke(language), fontWeight = FontWeight.Medium)
            }
        }
    }
}
