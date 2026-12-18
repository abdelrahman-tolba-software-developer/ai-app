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

    /** The write failed; nothing was stored and the index does not claim otherwise. */
    data object NotPersisted : MemorySaveResult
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

    fun find(id: String): MemoryItem? = index[id]

    /** Names of files quarantined as unparseable; they stay on disk. */
    fun quarantined(): List<String> = quarantinedNames.toList()

    /** The on-disk path an item is written to. */
    fun fileFor(id: String): Path = dir / "$id.json"

    /**
     * Persists one fact, merging an exact normalised duplicate instead of
     * adding a second item.
     */
    fun save(request: MemorySaveRequest): MemorySaveResult {
        val key = MemoryText.dedupKey(request.text)
        val now = nowMs()
        val existing = live().firstOrNull { MemoryText.dedupKey(it.text) == key }

        if (existing != null) {
            val updated = existing.copy(
                categories = (existing.categories + request.category).distinct(),
                importance = maxOf(existing.importance, request.importance)
                    .coerceIn(MemoryItem.MIN_IMPORTANCE, MemoryItem.MAX_IMPORTANCE),
                lastConfirmedAtMs = now,
            )
            return if (write(updated)) MemorySaveResult.Merged(updated) else MemorySaveResult.NotPersisted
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
}
