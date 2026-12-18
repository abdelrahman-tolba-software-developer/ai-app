package com.bonsai.chat.agent.schedule

import com.bonsai.chat.download.atomicRename
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Schedule persistence: one JSON file per Schedule under
 * `<root>/agent/schedules/<scheduleId>.json`.
 *
 * It follows the Memory Store's rules rather than the conversation store's:
 *
 *  - **Atomic writes.** Every write lands in `<name>.tmp` in the same
 *    directory, is flushed, and is promoted with the repository's existing
 *    okio atomic-rename helper. A torn write leaves the previous file or the
 *    new one, never half a Schedule.
 *  - **An in-memory index.** The directory is listed and parsed once, at
 *    construction. Every read after that is served from memory and every write
 *    updates memory; no operation re-reads the directory or re-parses unrelated
 *    files. There is no separate index file, because an index that can desync
 *    from its items is a second source of truth.
 *
 * A file that fails to parse is quarantined to `<name>.corrupt`, never deleted,
 * and is reported by [quarantined] so a later permissions screen can show a
 * "needs attention" row. The store degrades to an empty result rather than
 * throwing, exactly like the stores the app already has.
 */
class ScheduleStore(
    private val fs: FileSystem,
    private val rootDir: String,
) {

    // encodeDefaults: a Schedule file records its mode, state and trigger shape
    // explicitly even when they are the defaults, so a file written by an older,
    // narrower shape is distinguishable from a fresh one.
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    private val dir: Path get() = rootDir.toPath() / "agent" / "schedules"

    private val index = LinkedHashMap<String, Schedule>()

    private val quarantinedNames = mutableListOf<String>()

    private var sequence = 0

    init {
        loadIndex()
    }

    /** Every Schedule the index knows, oldest first. Served from memory. */
    fun all(): List<Schedule> = index.values.sortedWith(
        compareBy<Schedule> { it.createdAtMs }.thenBy { it.id },
    )

    /** Schedules still waiting for a trigger. */
    fun active(): List<Schedule> = all().filter(Schedule::isActive)

    fun find(id: String): Schedule? = index[id]

    /** Names of files quarantined as unparseable; they stay on disk. */
    fun quarantined(): List<String> = quarantinedNames.toList()

    /** The on-disk path a Schedule is written to. */
    fun fileFor(id: String): Path = dir / "$id.json"

    /**
     * Persists one Schedule, replacing an existing file with the same id.
     *
     * Returns false when the write could not land; the index is only ever told
     * about a write that actually landed, because an in-memory Schedule with no
     * file behind it would silently vanish at the next launch.
     */
    fun save(schedule: Schedule): Boolean {
        val persisted = runCatching {
            fs.createDirectories(dir)
            val target = fileFor(schedule.id)
            val tmp = dir / "${schedule.id}.json.tmp"
            fs.write(tmp) {
                writeUtf8(json.encodeToString(Schedule.serializer(), schedule))
                flush()
            }
            fs.atomicRename(tmp, target)
            true
        }.getOrDefault(false)
        if (persisted) index[schedule.id] = schedule
        return persisted
    }

    /** A fresh identifier that is not already in the index. */
    fun newId(nowMs: Long): String {
        var candidate: String
        do {
            candidate = "s_${nowMs}_${sequence++}"
        } while (index.containsKey(candidate))
        return candidate
    }

    private fun loadIndex() {
        runCatching {
            if (!fs.exists(dir)) return
            for (path in fs.list(dir)) {
                val name = path.name
                if (!name.endsWith(".json")) continue
                val parsed = runCatching {
                    json.decodeFromString(Schedule.serializer(), fs.read(path) { readUtf8() })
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
}
