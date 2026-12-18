package com.bonsai.chat.agent.grants

import com.bonsai.chat.download.atomicRename
import com.bonsai.chat.platform.currentTimeMillis
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

/**
 * Grant persistence: the whole authorisation list in one user-inspectable file
 * at `<root>/agent/grants.json`.
 *
 * ADR 0002 makes this file the deliberate exception to one-file-per-item — it is
 * small and the user is meant to be able to read it — but it keeps the two rules
 * every agent store follows:
 *
 *  - **Atomic writes.** Every write lands in `grants.json.tmp` in the same
 *    directory, is flushed, and is promoted with the repository's existing okio
 *    atomic-rename helper. A torn write leaves the previous list or the new one,
 *    never a half-written Grant — which matters because a half-written revocation
 *    would be indistinguishable from a Grant still held.
 *  - **An in-memory index.** The file is parsed once, at construction. Every
 *    read after that is served from memory and every write updates memory before
 *    it returns, so no coverage check re-reads the disk.
 *
 * A file that fails to parse is quarantined to `grants.corrupt`, never deleted,
 * and reported by [quarantined] so the permissions screen can show a
 * "needs attention" row. The store degrades to an empty list rather than
 * throwing, exactly like the stores the app already has.
 *
 * **Only [create] makes a Grant, and it demands a [GrantSource].** There is no
 * source that is not a user surface, so the store cannot record an authorisation
 * the user did not give: the "only a user creates a Grant" rule is enforced by
 * the shape of the API, not by a check inside it.
 */
class GrantStore(
    private val fs: FileSystem,
    private val rootDir: String,
    private val nowMs: () -> Long = { currentTimeMillis() },
) {

    // encodeDefaults: a Grant file records its mode, source and lifecycle
    // timestamps explicitly even when they are the defaults, so a file written by
    // an older, narrower shape stays distinguishable from a fresh one.
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    private val serializer = ListSerializer(Grant.serializer())

    private val dir: Path get() = rootDir.toPath() / "agent"

    /** The single on-disk file holding the whole list. */
    val file: Path get() = dir / "grants.json"

    private val index = LinkedHashMap<String, Grant>()

    private var quarantinedName: String? = null

    private var sequence = 0

    init {
        load()
    }

    /** Every Grant the index knows, oldest first. Served from memory. */
    fun all(): List<Grant> = index.values.sortedWith(
        compareBy<Grant> { it.createdAtMs }.thenBy { it.id },
    )

    /** Grants still held right now: unrevoked, unconsumed and unexpired. */
    fun active(now: Long = nowMs()): List<Grant> = all().filter { it.isActive(now) }

    /** Standing Grants still held right now — what the permissions screen leads with. */
    fun standing(now: Long = nowMs()): List<Grant> = all().filter { it.isLiveStanding(now) }

    fun find(id: String): Grant? = index[id]

    /** The quarantined file name, or null when nothing failed to parse. */
    fun quarantined(): String? = quarantinedName

    /**
     * The live standing Grant that already covers [toolName] at [scope], or null
     * when the user must be asked.
     *
     * Coverage is deliberately conservative: a broad Grant (null scope) covers
     * any invocation of its tool, while a scoped Grant covers only an exactly
     * equal scope. A [GrantMode.ONCE] Grant is never returned here — it is bound
     * to the step that created it and is consumed at settle, so it can never
     * cover a later invocation. Finer scope normalisation is left open by
     * ADR 0005 and must not be invented here.
     */
    fun coveringStanding(
        toolName: String,
        scope: GrantScope?,
        now: Long = nowMs(),
    ): Grant? = standing(now).firstOrNull { grant ->
        grant.toolName == toolName && (grant.scope == null || grant.scope == scope)
    }

    /**
     * Records a Grant the user just gave, and returns it — or null when the
     * write could not land, in which case nothing was authorised and the caller
     * must not act.
     *
     * A [GrantMode.STANDING] Grant is given an expiry of [ttlMs] from now,
     * clamped to [Grant.STANDING_MAX_TTL_MS]: the 90-day ceiling cannot be
     * exceeded even by a caller that asks for more, and there is no code path
     * here that extends an existing expiry — renewal is a fresh [create]. A
     * [GrantMode.ONCE] Grant carries no expiry; its bound is its step.
     */
    fun create(
        toolName: String,
        scope: GrantScope?,
        mode: GrantMode,
        source: GrantSource,
        ttlMs: Long = Grant.STANDING_DEFAULT_TTL_MS,
        now: Long = nowMs(),
    ): Grant? {
        val expiresAt = if (mode == GrantMode.STANDING) {
            now + ttlMs.coerceIn(1L, Grant.STANDING_MAX_TTL_MS)
        } else {
            null
        }
        val grant = Grant(
            id = newId(now),
            toolName = toolName,
            scope = scope,
            mode = mode,
            source = source,
            createdAtMs = now,
            expiresAtMs = expiresAt,
        )
        return if (write(grant)) grant else null
    }

    /**
     * Spends a [GrantMode.ONCE] Grant because its step settled. Idempotent: a
     * second call finds it already consumed and changes nothing. Returns false
     * only when the Grant is unknown or the write could not land.
     */
    fun consume(id: String, now: Long = nowMs()): Boolean {
        val existing = index[id] ?: return false
        if (existing.isConsumed) return true
        return write(existing.copy(consumedAtMs = now))
    }

    /**
     * Withdraws a Grant. Takes effect immediately: the index is updated before
     * this returns, so the next coverage check — including a schedule
     * re-validating at fire time — no longer sees it. Idempotent, and false only
     * when the Grant is unknown or the write could not land.
     */
    fun revoke(id: String, now: Long = nowMs()): Boolean {
        val existing = index[id] ?: return false
        if (existing.isRevoked) return true
        return write(existing.copy(revokedAtMs = now))
    }

    /**
     * Writes one Grant into the list and promotes the whole file atomically.
     *
     * The in-memory index is only ever told about a write that actually landed:
     * an in-memory Grant with no file behind it would silently vanish at the next
     * launch, and a revocation with no file behind it would silently resurrect.
     */
    private fun write(grant: Grant): Boolean {
        // Apply to the index first so the persisted list is the post-write state,
        // then roll the index back if the promote fails.
        val previous = index[grant.id]
        index[grant.id] = grant
        val persisted = runCatching {
            fs.createDirectories(dir)
            val tmp = dir / "grants.json.tmp"
            val snapshot = all()
            fs.write(tmp) {
                writeUtf8(json.encodeToString(serializer, snapshot))
                flush()
            }
            fs.atomicRename(tmp, file)
            true
        }.getOrDefault(false)
        if (!persisted) {
            if (previous == null) index.remove(grant.id) else index[grant.id] = previous
        }
        return persisted
    }

    private fun load() {
        runCatching {
            if (!fs.exists(file)) return
            val parsed = runCatching {
                json.decodeFromString(serializer, fs.read(file) { readUtf8() })
            }.getOrNull()
            if (parsed == null) {
                quarantine()
            } else {
                parsed.forEach { index[it.id] = it }
            }
        }
    }

    private fun quarantine() {
        val corrupt = dir / "grants.corrupt"
        runCatching { fs.atomicRename(file, corrupt) }
        quarantinedName = corrupt.name
    }

    private fun newId(now: Long): String {
        var candidate: String
        do {
            candidate = "g_${now}_${sequence++}"
        } while (index.containsKey(candidate))
        return candidate
    }
}
