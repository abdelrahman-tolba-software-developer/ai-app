package com.bonsai.chat.agent.memory

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.context.ContextBudget
import com.bonsai.chat.settings.AppSettings
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The memory block as the gate and the assembler see it.
 *
 * These are behaviour tests over the real [MemoryStore] and the real [AgentGate],
 * registered the way `AppGraph` registers them, so "off renders nothing" and
 * "a forgotten or replaced fact never reaches the prompt" are asserted against
 * the seam a turn actually reads — not against a private field.
 */
class MemoryPromptBlockTest {

    // ---- the gate decides whether it renders at all ----------------------

    @Test
    fun whileTheGateIsOffTheMemoryBlockIsNeverAskedToRender() = runTest {
        val store = storeWithLiveFacts()
        val block = MemoryPromptBlock(store)
        val gate = AgentGate { AppSettings(agentEnabled = false) }
        gate.registerPreTurnHook(block)
        gate.registerPromptBlock(block)

        gate.preTurn("message my manager")
        val blocks = gate.promptBlocks()

        assertEquals(emptyList(), blocks, "an off-state turn carries no agent block, memory included")
    }

    @Test
    fun whileTheGateIsOnTheMemoryBlockRendersAndRoutesToTheMemorySeam() = runTest {
        val store = storeWithLiveFacts()
        val block = MemoryPromptBlock(store)
        val gate = AgentGate { AppSettings(agentEnabled = true) }
        gate.registerPreTurnHook(block)
        gate.registerPromptBlock(block)

        gate.preTurn("message my manager")
        val blocks = gate.promptBlocks()

        assertEquals(1, blocks.size, "the block renders once the assistant is on")
        val rendered = blocks.single()
        assertTrue(rendered.startsWith(MemoryPromptBlock.HEADER), "it starts with the MEMORY sentinel")
        // The Agent Turn routes a block that is NOT the plan sentinel to the
        // assembler's memory seam, so this is what keeps memory out of the plan slot.
        assertFalse(rendered.startsWith("PLAN STATE"), "it is not mistaken for the plan state block")
        assertTrue(rendered.contains("Sara"), "the live manager fact reaches the prompt")
    }

    // ---- nothing forgotten or replaced reaches the prompt ----------------

    @Test
    fun supersededAndTombstonedFactsNeverReachThePrompt() = runTest {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my manager is Ahmed", MemoryCategory.CONTACTS))
        // A correction supersedes Ahmed; the old item stays on disk, out of live().
        store.save(request("my manager is Sara", MemoryCategory.CONTACTS))
        val forgotten = store.save(request("I prefer window seats", MemoryCategory.USER_PROFILE))
            as MemorySaveResult.Created
        store.tombstone(forgotten.item.id)

        val block = MemoryPromptBlock(store)
        block.onUserTurn("message my manager about the flight")
        val rendered = block.render()

        assertNotNull(rendered)
        assertTrue(rendered.contains("Sara"), "the current fact is carried")
        assertFalse(rendered.contains("Ahmed"), "a superseded fact never reaches the prompt")
        assertFalse(rendered.contains("window seats"), "a tombstoned fact never reaches the prompt")
    }

    // ---- an empty store renders nothing ---------------------------------

    @Test
    fun anEmptyStoreRendersNoBlock() = runTest {
        val block = MemoryPromptBlock(MemoryStore(FakeFileSystem(), ROOT) { 1_000L })

        block.onUserTurn("hello there")

        assertNull(block.render(), "with nothing stored there is nothing to say")
    }

    // ---- the profile baseline is carried on an otherwise empty query -----

    @Test
    fun theProfileBaselineRendersEvenWhenTheTurnMatchesNothing() = runTest {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my name is Layla", MemoryCategory.USER_PROFILE))
        val block = MemoryPromptBlock(store)

        block.onUserTurn("zzzzz qqqqq")
        val rendered = block.render()

        assertNotNull(rendered)
        assertTrue(rendered.contains("Layla"), "the always-included profile fact is carried regardless of the query")
    }

    // ---- the block is packed to its share of the budget ------------------

    @Test
    fun theRenderedBlockNeverExceedsTheMemoryCap() = runTest {
        val fs = FakeFileSystem()
        var now = 1_000L
        val store = MemoryStore(fs, ROOT) { now }
        // Far more matching facts than the memory block can hold, each long
        // enough that a few alone would blow the cap if they were all packed.
        repeat(60) { i ->
            now += 1
            store.save(
                request(
                    "alpha note number $i padded out with enough words to cost real tokens in the budget",
                    MemoryCategory.CONTEXT,
                ),
            )
        }
        val block = MemoryPromptBlock(store)

        block.onUserTurn("alpha")
        val rendered = block.render()

        assertNotNull(rendered)
        assertTrue(
            ContextBudget.estimateTokens(rendered) <= ContextBudget.MEMORY_CAP,
            "the block is packed to its cap so the assembler's ladder still applies: " +
                "${ContextBudget.estimateTokens(rendered)} > ${ContextBudget.MEMORY_CAP}",
        )
        // Packing to the cap must still drop facts, or the cap is meaningless:
        // the rendered bullet count is strictly below the sixty that matched.
        val bullets = rendered.lines().count { it.startsWith("- ") }
        assertTrue(bullets in 1 until 60, "the block carries some facts but not all sixty: $bullets")
    }

    // ---- helpers --------------------------------------------------------

    private fun storeWithLiveFacts(): MemoryStore {
        val fs = FakeFileSystem()
        val store = MemoryStore(fs, ROOT) { 1_000L }
        store.save(request("my manager is Sara", MemoryCategory.CONTACTS))
        return store
    }

    private fun request(
        text: String,
        category: MemoryCategory,
        provenance: MemoryProvenance = MemoryProvenance.USER_EXPLICIT,
        importance: Int = MemoryItem.DEFAULT_IMPORTANCE,
    ) = MemorySaveRequest(text, category, provenance, importance)

    private companion object {
        const val ROOT = "/models"
    }
}
