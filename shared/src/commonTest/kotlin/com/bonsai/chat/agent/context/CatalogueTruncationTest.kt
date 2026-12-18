package com.bonsai.chat.agent.context

import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.SideEffect
import com.bonsai.chat.agent.tools.Tool
import com.bonsai.chat.agent.tools.ToolRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Deterministic tool-catalogue truncation (ADR 0004): read-only tools and tools
 * holding a standing grant rank first, relevance (BM25) orders the rest, and the
 * catalogue is cut by dropping whole entries from the bottom — never mid-entry.
 */
class CatalogueTruncationTest {

    private fun tool(
        name: String,
        description: String,
        arg: String,
        sideEffect: SideEffect,
    ): Tool = FakeTool(
        name = name,
        description = description,
        args = listOf(FakeTool.arg(arg)),
        sideEffect = sideEffect,
    )

    private val maps = tool("maps.search", "search maps for places", "query", SideEffect.NONE)
    private val weather = tool("weather.now", "current weather report", "city", SideEffect.NONE)
    private val whatsapp = tool("whatsapp.open_chat", "open a chat with someone", "to", SideEffect.EXTERNAL)

    private fun lineTokens(tool: Tool) =
        ContextBudget.estimateTokens(ToolRegistry.renderLine(tool)) + 1

    @Test
    fun anEmptyRegistryRendersAnEmptyCatalogue() {
        assertEquals(
            "",
            CatalogueTruncation.renderTruncated(ToolRegistry(emptyList()), "anything", 1000),
        )
    }

    @Test
    fun aLargeBudgetRendersEveryEntryWholeInRankedOrder() {
        val registry = ToolRegistry(listOf(maps, weather, whatsapp))

        val catalogue = CatalogueTruncation.renderTruncated(registry, "maps", 100_000)

        val mapsAt = catalogue.indexOf(ToolRegistry.renderLine(maps))
        val weatherAt = catalogue.indexOf(ToolRegistry.renderLine(weather))
        val whatsappAt = catalogue.indexOf(ToolRegistry.renderLine(whatsapp))
        assertTrue(mapsAt >= 0 && weatherAt >= 0 && whatsappAt >= 0, "every entry is rendered")
        assertTrue(
            mapsAt < weatherAt && weatherAt < whatsappAt,
            "the relevant read-only tool leads, the external tool trails",
        )
    }

    @Test
    fun aBudgetForOneEntryCutsAtTheEntryBoundaryNeverMidEntry() {
        val registry = ToolRegistry(listOf(maps, weather, whatsapp))
        val ranked = CatalogueTruncation.rankTools(registry.all(), "maps") { false }
        val top = ToolRegistry.renderLine(ranked[0])

        // Exactly enough for the top entry and its newline, not the second.
        val catalogue = CatalogueTruncation.renderTruncated(
            registry,
            "maps",
            budgetTokens = ContextBudget.estimateTokens(top) + 1,
        )

        assertEquals(top, catalogue, "the top entry is kept whole and nothing else")
    }

    @Test
    fun aBudgetForTwoEntriesKeepsTheTopTwoWholeAndDropsTheRest() {
        val registry = ToolRegistry(listOf(maps, weather, whatsapp))
        val ranked = CatalogueTruncation.rankTools(registry.all(), "maps") { false }
        val t0 = lineTokens(ranked[0])
        val t1 = lineTokens(ranked[1])

        val catalogue = CatalogueTruncation.renderTruncated(registry, "maps", budgetTokens = t0 + t1)

        val lines = catalogue.split("\n")
        assertEquals(2, lines.size, "exactly two whole entries fit")
        assertEquals(ToolRegistry.renderLine(ranked[0]), lines[0])
        assertEquals(ToolRegistry.renderLine(ranked[1]), lines[1])
        // No line is ever a fragment: each is a complete rendered entry.
        val wholeEntries = registry.all().map { ToolRegistry.renderLine(it) }.toSet()
        assertTrue(lines.all { it in wholeEntries }, "no entry is cut mid-line")
    }

    @Test
    fun truncationIsDeterministicForTheSameInput() {
        val registry = ToolRegistry(listOf(maps, weather, whatsapp))
        val a = CatalogueTruncation.renderTruncated(registry, "maps", 40)
        val b = CatalogueTruncation.renderTruncated(registry, "maps", 40)
        assertEquals(a, b, "the same query and budget always cut the same way")
    }

    // ── ranking ────────────────────────────────────────────────────────────

    @Test
    fun aReadOnlyToolOutranksARelevantExternalTool() {
        val contacts = tool("contacts.lookup", "look a person up", "name", SideEffect.NONE)
        val relevantExternal = tool("maps.search", "search maps", "query", SideEffect.EXTERNAL)

        val ranked = CatalogueTruncation.rankTools(listOf(contacts, relevantExternal), "maps") { false }

        assertEquals(
            "contacts.lookup",
            ranked[0].name,
            "the priority tier (read-only) leads even when the other entry matches the query",
        )
    }

    @Test
    fun withinThePriorityTierTheRelevantToolRanksFirst() {
        val ranked = CatalogueTruncation.rankTools(listOf(weather, maps), "maps") { false }

        assertEquals("maps.search", ranked[0].name, "BM25 orders the tier by relevance")
        assertEquals("weather.now", ranked[1].name)
    }

    @Test
    fun aStandingGrantPromotesAnExternalToolIntoThePriorityTier() {
        val dialer = tool("dialer.call", "call a number", "number", SideEffect.EXTERNAL)
        val granted = tool("whatsapp.open_chat", "open a chat", "to", SideEffect.EXTERNAL)

        // "zzz" matches neither description, so only the grant can decide order.
        val ranked = CatalogueTruncation.rankTools(listOf(dialer, granted), "zzz") {
            it.name == "whatsapp.open_chat"
        }

        assertEquals(
            "whatsapp.open_chat",
            ranked[0].name,
            "a tool with a standing grant ranks ahead of one without",
        )
    }

    @Test
    fun rankingIsStableForEqualRelevance() {
        // Two read-only tools neither matching the query: registration order holds.
        val a = tool("alpha.one", "first tool", "x", SideEffect.NONE)
        val b = tool("beta.two", "second tool", "y", SideEffect.NONE)

        val ranked = CatalogueTruncation.rankTools(listOf(a, b), "zzz") { false }

        assertEquals(listOf("alpha.one", "beta.two"), ranked.map { it.name })
    }
}
