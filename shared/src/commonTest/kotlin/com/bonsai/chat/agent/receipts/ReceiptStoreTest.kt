package com.bonsai.chat.agent.receipts

import com.bonsai.chat.agent.StepOutcome
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Action-receipt persistence (ticket 17) on the spec layout
 * `agent/receipts/<idempotencyKey>.json`.
 *
 * The guarantees asserted here are the ones the ticket names: atomic writes with
 * an in-memory index, corrupt files quarantined rather than deleted, and pruning
 * that bounds the directory **without ever removing a receipt for an unsettled
 * step** — a DISPATCHED receipt is the crash window and is kept forever.
 */
class ReceiptStoreTest {

    private val root = "/models"
    private val receiptsDir = "$root/agent/receipts".toPath()

    @Test
    fun aSavedReceiptLandsOnTheSpecLayoutAndIsRebuiltFromDisk() {
        val fs = FakeFileSystem()
        val store = ReceiptStore(fs, root) { 0L }

        assertTrue(store.save(dispatched("k1")), "the write lands")
        assertEquals("k1", store.find("k1")?.idempotencyKey, "the index serves it")
        assertTrue(fs.exists(store.fileFor("k1")), "the file is at agent/receipts/<key>.json")
        assertEquals(
            listOf("k1.json"),
            fs.list(receiptsDir).map { it.name }.sorted(),
            "no .tmp is left behind by the atomic rename",
        )

        // A fresh store over the same directory reads the receipt back from disk.
        val reloaded = ReceiptStore(fs, root) { 0L }
        assertEquals("k1", reloaded.find("k1")?.idempotencyKey, "the index is rebuilt from the files")
    }

    @Test
    fun aSettleReplacesTheDispatchedReceiptForTheSameKey() {
        val fs = FakeFileSystem()
        val store = ReceiptStore(fs, root) { 0L }

        store.save(dispatched("k1"))
        store.save(settled("k1"))

        val receipt = store.find("k1")
        assertEquals(ReceiptPhase.SETTLED, receipt?.phase, "the settle replaces the dispatch")
        assertEquals(StepOutcome.COMPLETED, receipt?.outcome)
        assertEquals(
            listOf("k1.json"),
            fs.list(receiptsDir).map { it.name },
            "one file per key, replaced in place",
        )
    }

    @Test
    fun aCorruptReceiptIsQuarantinedNotDeletedAndDegradesToNoReceipt() {
        val fs = FakeFileSystem()
        fs.createDirectories(receiptsDir)
        fs.write(receiptsDir / "bad.json") { writeUtf8("this is not json") }

        val store = ReceiptStore(fs, root) { 0L }

        assertNull(store.find("bad"), "an unreadable receipt degrades to no receipt on file")
        assertEquals(listOf("bad.corrupt"), store.quarantined(), "and is reported as quarantined")
        assertTrue(fs.exists(receiptsDir / "bad.corrupt"), "the corrupt file is kept, never deleted")
        assertFalse(fs.exists(receiptsDir / "bad.json"), "it no longer masquerades as a receipt")
    }

    @Test
    fun pruneRemovesOnlyAnOldSettledReceiptWhosePlanHasSettled() {
        val fs = FakeFileSystem()
        val now = ReceiptStore.RETENTION_MS + 1
        val store = ReceiptStore(fs, root) { now }

        // Settled, older than retention, plan settled -> prunable.
        store.save(settled("old-settled", planId = "done", atMs = 0L, settledAt = 0L))
        // Settled and old, but its plan has NOT settled -> kept.
        store.save(settled("old-running", planId = "running", atMs = 0L, settledAt = 0L))
        // DISPATCHED (unsettled) and old -> never pruned, whatever its plan.
        store.save(dispatched("old-unknown", planId = "done", atMs = 0L))
        // Settled but recent -> kept.
        store.save(settled("recent", planId = "done", atMs = now, settledAt = now))

        val pruned = store.prune { planId -> planId == "done" }

        assertEquals(listOf("old-settled"), pruned, "only the old, settled, plan-settled receipt is pruned")
        assertNull(store.find("old-settled"))
        assertFalse(fs.exists(store.fileFor("old-settled")), "its file is gone")
        assertTrue(store.find("old-running") != null, "a receipt whose plan is not settled is never pruned")
        assertTrue(store.find("old-unknown") != null, "a DISPATCHED receipt is the crash window and is never pruned")
        assertTrue(fs.exists(store.fileFor("old-unknown")), "the unsettled receipt's file stays on disk")
        assertTrue(store.find("recent") != null, "a receipt within retention is kept")
    }

    private fun dispatched(key: String, planId: String = "p", atMs: Long = 0L): Receipt =
        Receipt.dispatched(key, planId, "s0", "maps.search", "{}", atMs)

    private fun settled(
        key: String,
        planId: String = "p",
        atMs: Long = 0L,
        settledAt: Long = 0L,
    ): Receipt = Receipt(
        idempotencyKey = key,
        planId = planId,
        stepId = "s0",
        toolName = "maps.search",
        canonicalArgs = "{}",
        phase = ReceiptPhase.SETTLED,
        dispatchedAtMs = atMs,
        settledAtMs = settledAt,
        outcome = StepOutcome.COMPLETED,
    )
}
