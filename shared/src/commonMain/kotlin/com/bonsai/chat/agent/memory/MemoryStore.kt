package com.bonsai.chat.agent.memory

import com.bonsai.chat.download.atomicRename
import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/** One fact the parser resolved, handed to the store to persist. */
data class MemorySaveRequest(
    val text: String,
    val category: MemoryCategory,
    val provenance: MemoryProvenance,
    val importance: Int,
)

/** What the store did with a [MemorySaveRequest]. */
sealed interface MemorySaveResult {
    /** A new item was written. */
    data class Created(val item: MemoryItem) : MemorySaveResult

    /** An exact normalised duplicate refreshed the existing item instead of adding a second. */
    data class Merged(val item: MemoryItem) : MemorySaveResult

    /**
     * A corrected fact replaced an earlier one with the same subject.
     *
     * [item] is the new version and records `supersedesId`; [replaced] is the
     * old version, now carrying `supersededById` and excluded from retrieval.
     * Neither file was deleted: the old version stays on disk.
     */
    data class Superseded(val item: MemoryItem, val replaced: MemoryItem) : MemorySaveResult

    /** The write failed; nothing was stored and the index does not claim otherwise. */
    data object NotPersisted : MemorySaveResult
}

/** What the store did with a forget or a restore. */
sealed interface MemoryForgetResult {
    /** The item now records its deletion time and is excluded from retrieval. */
    data class Tombstoned(val item: MemoryItem) : MemoryForgetResult

    /** The tombstone was lifted; the item is retrievable again. */
    data class Restored(val item: MemoryItem) : MemoryForgetResult

    /** No item with that id exists. */
    data object NotFound : MemoryForgetResult

    /** The write failed; the item is exactly as it was. */
    data object NotPersisted : MemoryForgetResult
}

/** What an in-place edit from the inspector did. */
sealed interface MemoryEditResult {
    /** The item now carries the edited text, categories and importance. */
    data class Edited(val item: MemoryItem) : MemoryEditResult

    /** No item with that id exists. */
    data object NotFound : MemoryEditResult

    /** The edited text is a secret-shaped run, so nothing was written. */
    data object RefusedSecret : MemoryEditResult

    /** The write failed; the item is exactly as it was. */
    data object NotPersisted : MemoryEditResult
}

/** What an export from the inspector did. */
sealed interface MemoryExportResult {
    /**
     * One JSON file of every non-tombstoned item was written to [path]; [count]
     * is how many items it holds. The path is what the inspector reports back.
     */
    data class Exported(val path: Path, val count: Int) : MemoryExportResult

    /** The file could not be written; nothing was exported. */
    data object Failed : MemoryExportResult
}

/**
 * Memory Item persistence: one JSON file per item under
 * `<root>/agent/memory/<memoryId>.json`.
 *
 * Two rules separate this from the conversation store, deliberately:
 *
 *  - **Atomic writes.** Every write lands in `<name>.tmp` in the same
 *    directory, is flushed, and is then promoted with the repository's
 *    existing okio atomic-rename helper. A torn write leaves the previous file
 *    or the new one, never half an item.
 *  - **An in-memory index.** The directory is listed and parsed once, at
 *    construction. Every read after that is served from memory and every
 *    write updates memory; no operation re-reads the directory or re-parses
 *    unrelated files. There is no separate index file, because an index that
 *    can desync from its items is a second source of truth.
 *
 * A file that fails to parse is quarantined to `<name>.corrupt`, never
 * deleted, and is reported by [quarantined] so a later permissions screen can
 * show a "needs attention" row.
 *
 * **Nothing is erased.** A forget writes a tombstone ([tombstone]) and a
 * correction writes a supersede link ([MemorySaveResult.Superseded]); both leave
 * the item's file in place and take it out of [live]. The one path that removes
 * a file is [purgeExpiredTombstones], and only for a tombstone older than
 * [MemoryItem.TOMBSTONE_RETENTION_MS].
 */
class MemoryStore(
    private val fs: FileSystem,
    private val rootDir: String,
    private val nowMs: () -> Long = { currentTimeMillis() },
) {

    // encodeDefaults: every item file records its provenance and importance
    // explicitly, even when they are the defaults. A file that silently omits
    // them is indistinguishable from a file written by an older, narrower shape.
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    private val dir: Path get() = rootDir.toPath() / "agent" / "memory"

    private val index = LinkedHashMap<String, MemoryItem>()

    private val quarantinedNames = mutableListOf<String>()

    private var sequence = 0

    init {
        loadIndex()
    }

    /** Every item the index knows, oldest first. Served from memory. */
    fun all(): List<MemoryItem> = index.values.sortedWith(
        compareBy<MemoryItem> { it.createdAtMs }.thenBy { it.id },
    )

    /** Items retrieval may use: neither tombstoned nor superseded. */
    fun live(): List<MemoryItem> = all().filter { it.deletedAtMs == null && it.supersededById == null }

    /** Items a forget removed. They are still on disk and still restorable. */
    fun tombstoned(): List<MemoryItem> = all().filter { it.deletedAtMs != null }

    /** Items a correction replaced. They are still on disk, out of retrieval. */
    fun superseded(): List<MemoryItem> = all().filter { it.supersededById != null }

    fun find(id: String): MemoryItem? = index[id]

    /** Names of files quarantined as unparseable; they stay on disk. */
    fun quarantined(): List<String> = quarantinedNames.toList()

    /** The on-disk path an item is written to. */
    fun fileFor(id: String): Path = dir / "$id.json"

    /**
     * Persists one fact, merging an exact normalised duplicate instead of
     * adding a second item, and superseding the one item that shares its
     * subject when the rest of the sentence changed.
     */
    fun save(request: MemorySaveRequest): MemorySaveResult {
        val key = MemoryText.dedupKey(request.text)
        val now = nowMs()
        val liveItems = live()
        val existing = liveItems.firstOrNull { MemoryText.dedupKey(it.text) == key }

        if (existing != null) {
            val updated = existing.copy(
                categories = (existing.categories + request.category).distinct(),
                importance = maxOf(existing.importance, request.importance)
                    .coerceIn(MemoryItem.MIN_IMPORTANCE, MemoryItem.MAX_IMPORTANCE),
                lastConfirmedAtMs = now,
            )
            return if (write(updated)) MemorySaveResult.Merged(updated) else MemorySaveResult.NotPersisted
        }

        // A correction: same subject, different rest. Only a *unique* subject
        // match supersedes — with several items sharing a subject there is no
        // way to tell which one the user meant, and guessing would silently
        // retire a fact they wanted. That case is left to the inspector.
        val subject = MemorySubjects.subjectOf(request.text)
        val sameSubject = if (subject == null) {
            emptyList()
        } else {
            liveItems.filter { MemorySubjects.subjectOf(it.text) == subject }
        }

        if (sameSubject.size == 1) {
            val old = sameSubject.single()
            val item = MemoryItem(
                id = newId(now),
                text = request.text,
                categories = listOf(request.category),
                // Replacing a stored fact is a correction of something stated
                // earlier, whatever the instruction itself was worded like.
                provenance = MemoryProvenance.USER_CORRECTION,
                importance = request.importance
                    .coerceIn(MemoryItem.MIN_IMPORTANCE, MemoryItem.MAX_IMPORTANCE),
                createdAtMs = now,
                lastConfirmedAtMs = now,
                supersedesId = old.id,
            )
            // The new version lands first: a supersededById pointing at an item
            // that does not exist would retire the fact with nothing to show
            // for it. If the second write fails the first is rolled back, so
            // retrieval never returns two versions of one fact.
            if (!write(item)) return MemorySaveResult.NotPersisted
            val replaced = old.copy(supersededById = item.id)
            if (!write(replaced)) {
                rollback(item)
                return MemorySaveResult.NotPersisted
            }
            return MemorySaveResult.Superseded(item, replaced)
        }

        val item = MemoryItem(
            id = newId(now),
            text = request.text,
            categories = listOf(request.category),
            provenance = request.provenance,
            importance = request.importance
                .coerceIn(MemoryItem.MIN_IMPORTANCE, MemoryItem.MAX_IMPORTANCE),
            createdAtMs = now,
            lastConfirmedAtMs = now,
        )
        return if (write(item)) MemorySaveResult.Created(item) else MemorySaveResult.NotPersisted
    }

    /**
     * Tombstones one item: it records its deletion time and leaves retrieval,
     * but its file stays exactly where it was. Nothing is erased, so a forget
     * can be undone for [MemoryItem.TOMBSTONE_RETENTION_MS].
     */
    fun tombstone(id: String): MemoryForgetResult {
        val existing = index[id] ?: return MemoryForgetResult.NotFound
        if (existing.deletedAtMs != null) return MemoryForgetResult.Tombstoned(existing)
        val updated = existing.copy(deletedAtMs = nowMs())
        return if (write(updated)) MemoryForgetResult.Tombstoned(updated) else MemoryForgetResult.NotPersisted
    }

    /** Lifts a tombstone. The item becomes retrievable again, unchanged. */
    fun restore(id: String): MemoryForgetResult {
        val existing = index[id] ?: return MemoryForgetResult.NotFound
        if (existing.deletedAtMs == null) return MemoryForgetResult.Restored(existing)
        val updated = existing.copy(deletedAtMs = null)
        return if (write(updated)) MemoryForgetResult.Restored(updated) else MemoryForgetResult.NotPersisted
    }

    /**
     * Edits one item in place from the inspector: its text, its categories and
     * its importance.
     *
     * This is a user correction of a badly-worded save, not a new fact, so it
     * rewrites the same item and the same file — it never opens a supersede
     * chain and never creates a second version. Provenance and the creation date
     * are preserved, and the confirmation stamp is refreshed so retrieval's
     * recency tiebreak reflects the edit. An edited text that is secret-shaped
     * is refused, exactly as a save of it would be, so the inspector cannot be
     * used to slip a credential past the parser.
     */
    fun edit(
        id: String,
        text: String,
        categories: List<MemoryCategory>,
        importance: Int,
    ): MemoryEditResult {
        val existing = index[id] ?: return MemoryEditResult.NotFound
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return MemoryEditResult.NotPersisted
        if (MemorySecrets.looksLikeSecret(trimmed)) return MemoryEditResult.RefusedSecret
        val updated = existing.copy(
            text = trimmed,
            categories = categories.distinct().ifEmpty { listOf(MemoryCategory.CONTEXT) },
            importance = importance.coerceIn(MemoryItem.MIN_IMPORTANCE, MemoryItem.MAX_IMPORTANCE),
            lastConfirmedAtMs = nowMs(),
        )
        return if (write(updated)) MemoryEditResult.Edited(updated) else MemoryEditResult.NotPersisted
    }

    /** The path the single export file is written to, under the app root. */
    fun exportFile(): Path = rootDir.toPath() / "agent" / EXPORT_FILE_NAME

    /**
     * Writes every non-tombstoned item — live *and* superseded, both of which
     * are still on disk and still the user's data — to one JSON file under the
     * app root, and reports where it landed. Tombstones are excluded: an item
     * the user forgot is not exported. Import is out of scope.
     *
     * The file is deliberately **not** written inside `agent/memory/`: that
     * directory is parsed one file per item at construction, so an export living
     * there would be read back as a corrupt item on the next launch. It sits one
     * level up, at `agent/<EXPORT_FILE_NAME>`, and is rewritten atomically like
     * every other write.
     */
    fun exportJson(): MemoryExportResult {
        val items = all().filter { it.deletedAtMs == null }
        return runCatching {
            fs.createDirectories(rootDir.toPath() / "agent")
            val target = exportFile()
            val tmp = rootDir.toPath() / "agent" / "$EXPORT_FILE_NAME.tmp"
            val body = json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(MemoryItem.serializer()),
                items,
            )
            fs.write(tmp) {
                writeUtf8(body)
                flush()
            }
            fs.atomicRename(tmp, target)
            MemoryExportResult.Exported(target, items.size) as MemoryExportResult
        }.getOrElse { MemoryExportResult.Failed }
    }

    /**
     * Deletes the files of tombstones older than the retention window and
     * returns the ids that were purged.
     *
     * This is the only path in the memory layer that removes a file, and it
     * only ever runs after the window has passed: a tombstone younger than
     * [MemoryItem.TOMBSTONE_RETENTION_MS] is left exactly as it is. The caller
     * reaches it through the Opt-in Gate.
     */
    fun purgeExpiredTombstones(): List<String> {
        val now = nowMs()
        val expired = index.values.filter { item ->
            val deletedAt = item.deletedAtMs ?: return@filter false
            now - deletedAt >= MemoryItem.TOMBSTONE_RETENTION_MS
        }
        val purged = mutableListOf<String>()
        for (item in expired) {
            val removed = runCatching {
                val path = fileFor(item.id)
                if (fs.exists(path)) fs.delete(path)
                !fs.exists(path)
            }.getOrDefault(false)
            if (removed) {
                index.remove(item.id)
                purged += item.id
            }
        }
        return purged
    }

    /** Undoes the write of an item that was created moments ago. */
    private fun rollback(item: MemoryItem) {
        val removed = runCatching {
            val path = fileFor(item.id)
            if (fs.exists(path)) fs.delete(path)
            !fs.exists(path)
        }.getOrDefault(false)
        // Only an item whose file is really gone leaves the index; otherwise
        // the next launch would resurrect it as a second live version.
        if (removed) index.remove(item.id)
    }

    private fun write(item: MemoryItem): Boolean {
        val persisted = runCatching {
            fs.createDirectories(dir)
            val target = fileFor(item.id)
            val tmp = dir / "${item.id}.json.tmp"
            fs.write(tmp) {
                writeUtf8(json.encodeToString(MemoryItem.serializer(), item))
                flush()
            }
            fs.atomicRename(tmp, target)
            true
        }.getOrDefault(false)
        // The index is only ever told about a write that actually landed: an
        // in-memory item with no file behind it would silently vanish at the
        // next launch.
        if (persisted) index[item.id] = item
        return persisted
    }

    private fun loadIndex() {
        runCatching {
            if (!fs.exists(dir)) return
            for (path in fs.list(dir)) {
                val name = path.name
                if (!name.endsWith(".json")) continue
                val parsed = runCatching {
                    json.decodeFromString(MemoryItem.serializer(), fs.read(path) { readUtf8() })
                }.getOrNull()
                if (parsed == null) quarantine(path) else index[parsed.id] = parsed
            }
        }
    }

    private fun quarantine(path: Path) {
        val corrupt = dir / "${path.name.removeSuffix(".json")}.corrupt"
        runCatching { fs.atomicRename(path, corrupt) }
        quarantinedNames += corrupt.name
    }

    private fun newId(now: Long): String {
        var candidate: String
        do {
            candidate = "m_${now}_${sequence++}"
        } while (index.containsKey(candidate))
        return candidate
    }

    companion object {
        /**
         * The single export file's name, under `<root>/agent/`. It is not a
         * `.json` item in `agent/memory/`, so it is never read back as an item.
         */
        const val EXPORT_FILE_NAME: String = "memory-export.json"
    }
}
