package com.bonsai.chat.agent.context

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The budget arithmetic of ADR 0004: a byte-length token estimate, a held-back
 * safety margin, per-block caps, and the one fixed eviction order — catalogue,
 * then memory, then plan state, then history — with the system header and the
 * generation reserve untouchable.
 */
class ContextBudgetTest {

    // ── token estimation ───────────────────────────────────────────────────

    @Test
    fun estimateIsCeilOfUtf8ByteLengthOverTwo() {
        assertEquals(0, ContextBudget.estimateTokens(""))
        // 4 ASCII bytes → ceil(4/2) = 2.
        assertEquals(2, ContextBudget.estimateTokens("abcd"))
        // 3 ASCII bytes → ceil(3/2) = 2 (rounds up, never down).
        assertEquals(2, ContextBudget.estimateTokens("abc"))
        // "é" is 2 UTF-8 bytes → 1 token.
        assertEquals(1, ContextBudget.estimateTokens("\u00E9"))
    }

    @Test
    fun estimateIsPessimisticForArabicWhichIsTwoBytesPerChar() {
        // Each Arabic char is 2 UTF-8 bytes; two chars → 4 bytes → 2 tokens.
        val arabic = "\u0639\u0645"
        assertEquals(4, arabic.encodeToByteArray().size)
        assertEquals(2, ContextBudget.estimateTokens(arabic))
    }

    @Test
    fun messageEstimateAddsThePerMessageFramingOverhead() {
        val messages = listOf(MessageContent("abcd"), MessageContent("ab"))
        // (2 + overhead) + (1 + overhead)
        val expected = (2 + ContextBudget.PER_MESSAGE_OVERHEAD) +
            (1 + ContextBudget.PER_MESSAGE_OVERHEAD)
        assertEquals(expected, ContextBudget.estimateMessagesTokens(messages))
    }

    // ── prompt budget: the safety margin is held back ──────────────────────

    @Test
    fun promptBudgetHoldsBackTheSafetyMarginAndTheGenerationReserve() {
        val budget = ContextBudget.promptBudget(8192, ContextBudget.AGENT_GENERATION_RESERVE)
        assertEquals(
            8192 - ContextBudget.SAFETY_MARGIN_TOKENS - ContextBudget.AGENT_GENERATION_RESERVE,
            budget,
        )
    }

    @Test
    fun promptBudgetNeverGoesNegativeWhenTheReserveExceedsTheWindow() {
        assertEquals(0, ContextBudget.promptBudget(100, ContextBudget.AGENT_GENERATION_RESERVE))
    }

    // ── allocation: the gate decides whether agent blocks exist at all ─────

    @Test
    fun gateOffAllocatesNothingToCatalogueMemoryOrPlanAndGivesHistoryTheRest() {
        val budget = 7680
        val allocation = ContextBudget.allocate(budget = budget, agentEnabled = false)

        assertEquals(0, allocation.catalogue, "no catalogue is allocated while off")
        assertEquals(0, allocation.memory, "no memory block is allocated while off")
        assertEquals(0, allocation.planState, "no plan state block is allocated while off")
        assertEquals(budget - allocation.systemHeader, allocation.history)
    }

    @Test
    fun gateOnAllocatesEachPresentBlockItsCapAndHistoryTheRemainder() {
        val budget = 7680
        val allocation = ContextBudget.allocate(
            budget = budget,
            agentEnabled = true,
            hasCatalogue = true,
            hasMemory = true,
            hasPlanState = true,
        )

        assertEquals(ContextBudget.CATALOGUE_CAP, allocation.catalogue)
        assertEquals(ContextBudget.MEMORY_CAP, allocation.memory)
        assertEquals(ContextBudget.PLAN_CAP, allocation.planState)
        assertTrue(allocation.history > 0, "history gets the remainder")
        assertTrue(allocation.total <= budget, "the allocation never exceeds the budget")
    }

    @Test
    fun anAbsentBlockIsNotAllocatedEvenWithTheGateOn() {
        val allocation = ContextBudget.allocate(
            budget = 7680,
            agentEnabled = true,
            hasCatalogue = true,
            hasMemory = false,
            hasPlanState = false,
        )

        assertEquals(ContextBudget.CATALOGUE_CAP, allocation.catalogue)
        assertEquals(0, allocation.memory, "no memory block present, none allocated")
        assertEquals(0, allocation.planState, "no plan state present, none allocated")
    }

    // ── the fixed eviction order ───────────────────────────────────────────

    private val full = ContextBudget.Allocation(
        systemHeader = ContextBudget.SYSTEM_HEADER_CAP, // 600
        catalogue = ContextBudget.CATALOGUE_CAP,        // 900
        memory = ContextBudget.MEMORY_CAP,              // 700
        planState = ContextBudget.PLAN_CAP,             // 500
        history = 1000,
    ) // total 3700

    @Test
    fun aSmallOverrunShrinksTheCatalogueFirstAndNothingElse() {
        val shrunk = ContextBudget.shrinkToFit(full, budget = full.total - 100)!!

        assertEquals(full.catalogue - 100, shrunk.catalogue, "the catalogue absorbs a small overrun")
        assertEquals(full.memory, shrunk.memory, "memory is untouched")
        assertEquals(full.planState, shrunk.planState, "plan state is untouched")
        assertEquals(full.history, shrunk.history, "history is untouched")
        assertEquals(full.systemHeader, shrunk.systemHeader, "the header is untouchable")
    }

    @Test
    fun onceTheCatalogueHitsItsFloorMemoryShrinksNext() {
        // Shrink 500: catalogue gives up its 400 excess to the floor, memory the rest.
        val shrunk = ContextBudget.shrinkToFit(full, budget = full.total - 500)!!

        assertEquals(ContextBudget.CATALOGUE_FLOOR, shrunk.catalogue, "catalogue stopped at its floor")
        assertEquals(full.memory - 100, shrunk.memory, "memory absorbed the remainder")
        assertEquals(full.planState, shrunk.planState)
        assertEquals(full.history, shrunk.history)
    }

    @Test
    fun onceMemoryHitsItsFloorPlanStateShrinksNext() {
        // Shrink 900: catalogue 400 + memory 400 to floors, plan gives 100.
        val shrunk = ContextBudget.shrinkToFit(full, budget = full.total - 900)!!

        assertEquals(ContextBudget.CATALOGUE_FLOOR, shrunk.catalogue)
        assertEquals(ContextBudget.MEMORY_FLOOR, shrunk.memory)
        assertEquals(full.planState - 100, shrunk.planState, "plan state absorbed the remainder")
        assertEquals(full.history, shrunk.history, "history is still untouched")
    }

    @Test
    fun historyIsEvictedLastAfterEveryBlockReachedItsFloor() {
        // Shrink 1200: catalogue 400 + memory 400 + plan 250 to floors = 1050, history gives 150.
        val shrunk = ContextBudget.shrinkToFit(full, budget = full.total - 1200)!!

        assertEquals(ContextBudget.CATALOGUE_FLOOR, shrunk.catalogue)
        assertEquals(ContextBudget.MEMORY_FLOOR, shrunk.memory)
        assertEquals(ContextBudget.PLAN_FLOOR, shrunk.planState)
        assertEquals(full.history - 150, shrunk.history, "history is evicted only after the blocks")
        assertTrue(shrunk.total <= full.total - 1200)
    }

    @Test
    fun shrinkReturnsNullWhenEvenTheUntouchableHeaderExceedsTheBudget() {
        val headerOnly = ContextBudget.Allocation(
            systemHeader = 5000,
            catalogue = 0,
            memory = 0,
            planState = 0,
            history = 0,
        )

        assertNull(
            ContextBudget.shrinkToFit(headerOnly, budget = 100),
            "a header that cannot fit means CONTEXT_TOO_SMALL, never an oversized prompt",
        )
    }

    @Test
    fun shrinkIsANoOpWhenTheAllocationAlreadyFits() {
        val fits = ContextBudget.Allocation(100, 100, 100, 100, 100)
        assertEquals(fits, ContextBudget.shrinkToFit(fits, budget = fits.total))
    }
}
