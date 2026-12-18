package com.bonsai.chat.agent.receipts

import com.bonsai.chat.download.atomicRename
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Action-receipt persistence: one JSON file per receipt under
 * `<root>/agent/receipts/<idempotencyKey>.json` (spec § Persistence layout).
 *
 * It follows the same rules every agent store follows (ADR 0002), matching
 * `PlanStore`, `ScheduleStore` and `MemoryStore` rather than reinventing them:
 *
 *  - **Atomic writes.** Every write lands in `<key>.json.tmp` in the same
 *    directory, is flushed, and is promoted with the repository's existing okio
 *    atomic-rename helper. This is the whole point of a write-ahead receipt: a
 *    torn write must leave either the previous receipt or the new one, never half
 *    a receipt, because a half-written settle would be indistinguishable from a
 *    step still in the crash window.
 *  - **An in-memory index.** The directory is listed and parsed once, at
 *    construction. Every read after that is served from memory and every write
 *    updates memory only once the write has landed; no operation re-reads the
 *    directory. There is no separate index file, because an index that can desync
 *    from its receipts would be a second source of truth about whether an action
 *    already happened.
 *
 * A file that fails to parse is quarantined to `<key>.corrupt`, never deleted,
 * and reported by [quarantined]. A corrupt receipt degrades to "no receipt on
 * file" for its key rather than throwing — which is the safe direction, since the
 * dedup gate then dispatches normally instead of replaying a record it cannot read.
 *
 * The store knows nothing about the gate: it is reached only through the
 * orchestrator, which wraps every dispatch in [com.bonsai.chat.agent.AgentGate],
 * so with the assistant off no receipt is written and nothing is dispatched.
 */
class ReceiptStore(
    private val fs: FileSystem,
    private val rootDir: String,
    private val nowMs: () -> Long,
) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    private val dir: Path get() = rootDir.toPath() / "agent" / "receipts"

    private val index = LinkedHashMap<String, Receipt>()

    private val quarantinedNames = mutableListOf<String>()

    init {
        loadIndex()
    }

    /** The receipt on file for [idempotencyKey], or null when there is none. */
    fun find(idempotencyKey: String): Receipt? = index[idempotencyKey]

    /** Every receipt the index knows, oldest dispatch first. Served from memory. */
    fun all(): List<Receipt> = index.values.sortedWith(
        compareBy<Receipt> { it.dispatchedAtMs }.thenBy { it.idempotencyKey },
    )

    /** Names of files quarantined as unparseable; they stay on disk. */
    fun quarantined(): List<String> = quarantinedNames.toList()

    /** The on-disk path a receipt is written to, keyed by its idempotency key. */
    fun fileFor(idempotencyKey: String): Path = dir / "$idempotencyKey.json"

    /**
     * Persists one receipt, replacing an existing receipt for the same key.
     *
     * Returns false when the write could not land; the index is only ever told
     * about a write that actually landed. The write-ahead guarantee depends on
     * this: the orchestrator calls the tool **only after** the DISPATCHED write
     * returns true, so a receipt in memory always has a file behind it.
     */
    fun save(receipt: Receipt): Boolean {
        val persisted = runCatching {
            fs.createDirectories(dir)
            val target = fileFor(receipt.idempotencyKey)
            val tmp = dir / "${receipt.idempotencyKey}.json.tmp"
            fs.write(tmp) {
                writeUtf8(json.encodeToString(Receipt.serializer(), receipt))
                flush()
            }
            fs.atomicRename(tmp, target)
            true
        }.getOrDefault(false)
        if (persisted) index[receipt.idempotencyKey] = receipt
        return persisted
    }

    /**
     * Prunes receipts older than [RETENTION_MS] that belong to settled plans, and
     * returns the keys removed. Called at startup (through the gate) to bound the
     * directory.
     *
     * **Pruning never removes a receipt for an unsettled step.** A receipt still
     * in [ReceiptPhase.DISPATCHED] is the crash window: it is the only record that
     * an action may have fired without settling, so it is kept forever regardless
     * of age, and [isPlanSettled] is not even consulted for it. A settled receipt
     * is only removed once its own plan has reached a terminal status too, so a
     * receipt is never pruned out from under a plan that could still be resumed.
     *
     * [isPlanSettled] reports whether the plan a receipt belongs to has settled,
     * supplied by the caller (the orchestrator reads it from the plan store) so
     * this store keeps no dependency on the plan layer.
     */
    fun prune(isPlanSettled: (planId: String) -> Boolean): List<String> {
        val now = nowMs()
        val prunable = index.values.filter { receipt ->
            receipt.phase == ReceiptPhase.SETTLED &&
                now - (receipt.settledAtMs ?: receipt.dispatchedAtMs) >= RETENTION_MS &&
                isPlanSettled(receipt.planId)
        }
        val pruned = mutableListOf<String>()
        for (receipt in prunable) {
            val removed = runCatching {
                val path = fileFor(receipt.idempotencyKey)
                if (fs.exists(path)) fs.delete(path)
                !fs.exists(path)
            }.getOrDefault(false)
            // Only a receipt whose file is really gone leaves the index, so a
            // failed delete can never make the store forget an action happened.
            if (removed) {
                index.remove(receipt.idempotencyKey)
                pruned += receipt.idempotencyKey
            }
        }
        return pruned
    }

    private fun loadIndex() {
        runCatching {
            if (!fs.exists(dir)) return
            for (path in fs.list(dir)) {
                val name = path.name
                if (!name.endsWith(".json")) continue
                val parsed = runCatching {
                    json.decodeFromString(Receipt.serializer(), fs.read(path) { readUtf8() })
                }.getOrNull()
                if (parsed == null) quarantine(path) else index[parsed.idempotencyKey] = parsed
            }
        }
    }

    private fun quarantine(path: Path) {
        val corrupt = dir / "${path.name.removeSuffix(".json")}.corrupt"
        runCatching { fs.atomicRename(path, corrupt) }
        quarantinedNames += corrupt.name
    }

    companion object {
        /** Receipts older than 90 days and belonging to settled plans are pruned. */
        const val RETENTION_MS: Long = 90L * 24 * 60 * 60 * 1000
    }
}
