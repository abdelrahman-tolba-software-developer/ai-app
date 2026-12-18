package com.bonsai.chat.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.bonsai.chat.AppGraph
import com.bonsai.chat.agent.memory.MemoryCategory
import com.bonsai.chat.agent.memory.MemoryExportResult
import com.bonsai.chat.agent.memory.MemoryItem
import com.bonsai.chat.agent.memory.MemoryProvenance
import com.bonsai.chat.ui.common.IconTap
import com.bonsai.chat.ui.common.ScreenPadding
import com.bonsai.chat.ui.common.SectionCard
import com.bonsai.chat.ui.common.Tag
import com.bonsai.chat.ui.common.dayLabel
import com.bonsai.chat.ui.theme.ChevronIcon
import com.bonsai.chat.ui.theme.Shapes
import com.bonsai.chat.ui.theme.ShieldLockIcon
import com.bonsai.chat.ui.theme.Spacing
import com.bonsai.chat.ui.theme.statusColors
import com.bonsai.chat.ui.theme.tabular

/**
 * The memory inspector (spec § Inspection): everything the assistant believes
 * about the user, grouped by category, with provenance, importance and dates,
 * and edit, delete and restore in place.
 *
 * It is reached only from the Assistant section of Settings, and only while the
 * assistant switch is on, so it never shows a store the gate has not been asked
 * to build. It reads [com.bonsai.chat.agent.memory.MemoryStore], which — like the
 * Grant store the permissions screen reads — is a plain in-memory index with no
 * observable flow, so the list is snapshotted into a `revision`-keyed `remember`
 * and the counter is bumped after every edit, delete or restore. The change
 * lands in the store's index before the call returns, so the next composition
 * already reflects it.
 *
 * **Nothing is erased here.** Delete is a tombstone: the item records its
 * deletion time, leaves retrieval, and moves into the Deleted group where it
 * stays restorable for thirty days — the same contract the forget command holds.
 * Superseded items are shown apart from live ones and marked as replaced, so a
 * fact the assistant no longer uses is still visible and never mistaken for a
 * current one. A file that could not be parsed is quarantined by the store and
 * surfaces here as a "needs attention" banner rather than vanishing.
 *
 * Settings chrome is English throughout this app (see the permissions screen),
 * so the labels below are English. A stored fact's own text is rendered with
 * content-resolved direction, so an Arabic memory reads right-to-left inside the
 * English shell and the layout mirrors correctly when the system is Arabic.
 */
@Composable
fun MemoryInspectorScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val store = AppGraph.memoryStore

    var revision by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    var editingId by remember { mutableStateOf<String?>(null) }

    val all = remember(revision) { store.all() }
    val quarantined = remember(revision) { store.quarantined() }

    // Partition the one snapshot into the three states the inspector must keep
    // visibly apart: live (retrievable), superseded (replaced, out of retrieval)
    // and tombstoned (forgotten, restorable). Nothing is dropped.
    val live = all.filter { it.deletedAtMs == null && it.supersededById == null }
    val superseded = all.filter { it.supersededById != null }
    val tombstoned = all.filter { it.deletedAtMs != null }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(ScreenPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.xl),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTap(onClick = onBack) { ChevronIcon(size = 22.dp) }
            Spacer(Modifier.width(Spacing.sm))
            Column(Modifier.weight(1f)) {
                Text("Memory", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Everything the assistant believes about you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }

        Button(
            onClick = {
                notice = when (val result = store.exportJson()) {
                    is MemoryExportResult.Exported ->
                        "Exported ${result.count} memor${if (result.count == 1) "y" else "ies"} to ${result.path}"
                    MemoryExportResult.Failed -> "Export failed — nothing was written."
                }
                revision++
            },
            shape = Shapes.field,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Export all to a file")
        }

        notice?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.primary)
        }

        if (quarantined.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                ShieldLockIcon(size = 18.dp, tint = status.warning)
                Text(
                    "${quarantined.size} stored memory file" +
                        "${if (quarantined.size == 1) "" else "s"} could not be read and " +
                        "${if (quarantined.size == 1) "was" else "were"} set aside. It needs attention.",
                    style = MaterialTheme.typography.bodySmall,
                    color = status.warning,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        SectionCard(
            title = "Stored",
            subtitle = "Grouped by category. Provenance tells a fact you stated from one you " +
                "corrected — there is no invented confidence number.",
        ) {
            if (live.isEmpty()) {
                Text(
                    "Nothing is stored yet. Ask the assistant to remember something and it " +
                        "will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            } else {
                MemoryCategory.entries.forEach { category ->
                    val inCategory = live.filter { it.category == category }
                    if (inCategory.isEmpty()) return@forEach
                    GroupHeader(categoryLabel(category), inCategory.size)
                    ItemList(
                        items = inCategory,
                        editingId = editingId,
                        onEdit = { editingId = it },
                        onCancelEdit = { editingId = null },
                        onSave = { id, text, cat, importance ->
                            notice = editNotice(store.edit(id, text, listOf(cat), importance))
                            editingId = null
                            revision++
                        },
                        onDelete = { id ->
                            store.tombstone(id)
                            notice = "Moved to Deleted. It stays restorable for 30 days."
                            revision++
                        },
                    )
                }
            }
        }

        if (superseded.isNotEmpty()) {
            SectionCard(
                title = "Superseded",
                subtitle = "Facts a later correction replaced. They stay on disk but never reach " +
                    "the assistant again.",
            ) {
                ItemList(
                    items = superseded,
                    editingId = null,
                    stateTag = "Replaced",
                )
            }
        }

        if (tombstoned.isNotEmpty()) {
            SectionCard(
                title = "Deleted",
                subtitle = "Forgotten, not erased. Restorable for 30 days, then purged.",
            ) {
                ItemList(
                    items = tombstoned,
                    editingId = null,
                    stateTag = "Deleted",
                    onRestore = { id ->
                        store.restore(id)
                        notice = "Restored. It is retrievable again."
                        revision++
                    },
                )
            }
        }
    }
}

/** A small group heading with a tabular count. */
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
 * A divided run of memory rows sharing one action set. Live rows edit and
 * delete; superseded and tombstoned rows are read-only apart from a tombstone's
 * Restore, and carry a [stateTag] so their state is unmistakable.
 */
@Composable
private fun ItemList(
    items: List<MemoryItem>,
    editingId: String?,
    stateTag: String? = null,
    onEdit: ((String) -> Unit)? = null,
    onCancelEdit: (() -> Unit)? = null,
    onSave: ((id: String, text: String, category: MemoryCategory, importance: Int) -> Unit)? = null,
    onDelete: ((String) -> Unit)? = null,
    onRestore: ((String) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    items.forEachIndexed { index, item ->
        if (index > 0) HorizontalDivider(color = scheme.outlineVariant)
        if (editingId == item.id && onSave != null && onCancelEdit != null) {
            key(item.id) {
                EditRow(
                    item = item,
                    onCancel = onCancelEdit,
                    onSave = { text, category, importance -> onSave(item.id, text, category, importance) },
                )
            }
        } else {
            ItemRow(
                item = item,
                stateTag = stateTag,
                onEdit = onEdit?.let { { it(item.id) } },
                onDelete = onDelete?.let { { it(item.id) } },
                onRestore = onRestore?.let { { it(item.id) } },
            )
        }
    }
}

/** One read-only memory row: text, category, provenance, importance and dates. */
@Composable
private fun ItemRow(
    item: MemoryItem,
    stateTag: String?,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onRestore: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    val status = statusColors
    val retired = stateTag != null

    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Content-resolved direction: an Arabic fact reads right-to-left even
            // inside this English chrome, and a retired fact is de-emphasised.
            Text(
                item.text,
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                color = if (retired) scheme.onSurfaceVariant else scheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Spacing.sm))
            Tag(
                text = stateTag ?: categoryLabel(item.category),
                container = when {
                    stateTag == "Deleted" -> scheme.errorContainer
                    retired -> scheme.surfaceVariant
                    else -> scheme.primaryContainer
                },
                contentColor = when {
                    stateTag == "Deleted" -> scheme.onErrorContainer
                    retired -> scheme.onSurfaceVariant
                    else -> scheme.onPrimaryContainer
                },
            )
        }
        Text(
            buildString {
                append(provenanceLabel(item.provenance))
                append(" · Importance ").append(item.importance).append("/5")
                if (retired) {
                    append(" · ").append(categoryLabel(item.category))
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        Text(
            buildString {
                append("Saved ").append(dayLabel(item.createdAtMs))
                val confirmed = maxOf(item.createdAtMs, item.lastConfirmedAtMs)
                if (confirmed > item.createdAtMs) append(" · Confirmed ").append(dayLabel(confirmed))
                item.deletedAtMs?.let { append(" · Deleted ").append(dayLabel(it)) }
            },
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = scheme.onSurfaceVariant,
        )
        if (onEdit != null || onDelete != null || onRestore != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                onEdit?.let {
                    TextButton(onClick = it) { Text("Edit", fontWeight = FontWeight.Medium) }
                }
                onDelete?.let {
                    TextButton(
                        onClick = it,
                        colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                    ) { Text("Delete", fontWeight = FontWeight.Medium) }
                }
                onRestore?.let {
                    TextButton(
                        onClick = it,
                        colors = ButtonDefaults.textButtonColors(contentColor = status.success),
                    ) { Text("Restore", fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}

/** The in-place editor for one live item: text, a single category, importance. */
@Composable
private fun EditRow(
    item: MemoryItem,
    onCancel: () -> Unit,
    onSave: (text: String, category: MemoryCategory, importance: Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var text by remember { mutableStateOf(item.text) }
    var category by remember { mutableStateOf(item.category) }
    var importance by remember { mutableIntStateOf(item.importance) }

    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            shape = Shapes.field,
            textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Category",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
        }
        CategoryChips(selected = category, onSelect = { category = it })
        Text(
            "Importance",
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            (MemoryItem.MIN_IMPORTANCE..MemoryItem.MAX_IMPORTANCE).forEach { value ->
                FilterChip(
                    selected = importance == value,
                    onClick = { importance = value },
                    shape = Shapes.chip,
                    label = { Text(value.toString()) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            TextButton(onClick = onCancel) { Text("Cancel") }
            TextButton(
                onClick = { onSave(text, category, importance) },
                enabled = text.isNotBlank(),
            ) { Text("Save", fontWeight = FontWeight.Medium) }
        }
    }
}

/** The five categories as a single-select chip row. */
@Composable
private fun CategoryChips(selected: MemoryCategory, onSelect: (MemoryCategory) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        MemoryCategory.entries.forEach { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onSelect(category) },
                shape = Shapes.chip,
                label = { Text(categoryLabel(category)) },
            )
        }
    }
}

/** The English chrome label for a category. */
private fun categoryLabel(category: MemoryCategory): String = when (category) {
    MemoryCategory.LOCATIONS -> "Locations"
    MemoryCategory.CONTACTS -> "Contacts"
    MemoryCategory.USER_PROFILE -> "Profile"
    MemoryCategory.TASKS -> "Tasks"
    MemoryCategory.CONTEXT -> "Context"
}

/** The English chrome label for a provenance: a stated fact vs. a correction. */
private fun provenanceLabel(provenance: MemoryProvenance): String = when (provenance) {
    MemoryProvenance.USER_EXPLICIT -> "Stated by you"
    MemoryProvenance.USER_CORRECTION -> "Your correction"
}

/** The notice an in-place edit produced, or null when there is nothing to say. */
private fun editNotice(result: com.bonsai.chat.agent.memory.MemoryEditResult): String? =
    when (result) {
        is com.bonsai.chat.agent.memory.MemoryEditResult.Edited -> "Saved."
        com.bonsai.chat.agent.memory.MemoryEditResult.RefusedSecret ->
            "That looks like a password or token, so it was not saved."
        com.bonsai.chat.agent.memory.MemoryEditResult.NotFound -> null
        com.bonsai.chat.agent.memory.MemoryEditResult.NotPersisted -> "Could not save the change."
    }
