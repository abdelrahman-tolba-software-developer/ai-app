package com.bonsai.chat.agent.plan

import com.bonsai.chat.download.atomicRename
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Plan persistence: one JSON file per Plan under `<root>/agent/plans/<planId>.json`.
 *
 * It follows the same rules every agent store follows (ADR 0002), matching
 * `ScheduleStore` and `MemoryStore` rather than reinventing them:
 *
 *  - **Atomic writes.** Every write lands in `<id>.json.tmp` in the same
 *    directory, is flushed, and is promoted with the repository's existing okio
 *    atomic-rename helper. A torn write leaves the previous Plan or the new one,
 *    never half a Plan — which matters because a half-written phase change would
 *    be indistinguishable from a step that never settled.
 *  - **An in-memory index.** The directory is listed and parsed once, at
 *    construction. Every read after that is served from memory and every write
 *    updates memory only once the write has landed; no operation re-reads the
 *    directory or re-parses unrelated files. There is no separate index file,
 *    because an index that can desync from its plans is a second source of truth.
 *
 * A file that fails to parse is quarantined to `<id>.corrupt`, never deleted, and
 * reported by [quarantined] so a later "needs attention" row can surface it. The
 * store degrades to an empty result rather than throwing, exactly like the stores
 * the app already has.
 *
 * The store knows nothing about the gate: it is reached only through the
 * orchestrator, which wraps every call in [com.bonsai.chat.agent.AgentGate], so
 * with the assistant off nothing is written and a persisted plan stays read-only.
 */
class PlanStore(
    private val fs: FileSystem,
    private val rootDir: String,
) {

    // encodeDefaults: a Plan file records its phases, outcomes and flags
    // explicitly even when they are the defaults, so a file written by an older,
    // narrower shape stays distinguishable from a fresh one.
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    private val dir: Path get() = rootDir.toPath() / "agent" / "plans"

    private val index = LinkedHashMap<String, Plan>()

    private val quarantinedNames = mutableListOf<String>()

    private var sequence = 0

    init {
        loadIndex()
    }

    /** Every Plan the index knows, oldest first. Served from memory. */
    fun all(): List<Plan> = index.values.sortedWith(
        compareBy<Plan> { it.createdAtMs }.thenBy { it.id },
    )

    /** Plans that have not reached a terminal status yet. */
    fun active(): List<Plan> = all().filter { plan ->
        plan.status == PlanStatus.PENDING ||
            plan.status == PlanStatus.RUNNING ||
            plan.status == PlanStatus.WAITING_FOR_USER
    }

    fun find(id: String): Plan? = index[id]

    /** Names of files quarantined as unparseable; they stay on disk. */
    fun quarantined(): List<String> = quarantinedNames.toList()

    /** The on-disk path a Plan is written to. */
    fun fileFor(id: String): Path = dir / "$id.json"

    /**
     * Persists one Plan, replacing an existing file with the same id.
     *
     * Returns false when the write could not land; the index is only ever told
     * about a write that actually landed, because an in-memory Plan with no file
     * behind it would silently vanish at the next launch, and a phase change with
     * no file behind it would silently roll back.
     */
    fun save(plan: Plan): Boolean {
        val persisted = runCatching {
            fs.createDirectories(dir)
            val target = fileFor(plan.id)
            val tmp = dir / "${plan.id}.json.tmp"
            fs.write(tmp) {
                writeUtf8(json.encodeToString(Plan.serializer(), plan))
                flush()
            }
            fs.atomicRename(tmp, target)
            true
        }.getOrDefault(false)
        if (persisted) index[plan.id] = plan
        return persisted
    }

    /** A fresh identifier that is not already in the index. */
    fun newId(nowMs: Long): String {
        var candidate: String
        do {
            candidate = "p_${nowMs}_${sequence++}"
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
                    json.decodeFromString(Plan.serializer(), fs.read(path) { readUtf8() })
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
