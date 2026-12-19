package com.bonsai.chat.agent.tools

import com.bonsai.chat.agent.testing.FakeTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The registry's contract: what the model may invoke is declared data, checked
 * once at construction, and an unknown name from the model is a question with a
 * null answer rather than a crash.
 */
class ToolRegistryTest {

    @Test
    fun aWellFormedRegistryExposesItsToolsInRegistrationOrder() {
        val maps = MapsSearchTool()
        val other = FakeTool(name = "fake.tool")
        val registry = ToolRegistry(listOf(maps, other))

        assertEquals(2, registry.size)
        assertEquals(listOf("maps.search", "fake.tool"), registry.names())
        assertEquals(listOf(maps, other), registry.all())
        assertTrue("maps.search" in registry)
        assertFalse("whatsapp.open_chat" in registry)
    }

    @Test
    fun anUnknownNameFromTheModelIsNullAndNeverAnException() {
        val registry = ToolRegistry(listOf(MapsSearchTool()))

        assertNull(registry.find("whatsapp.open_chat"), "an invented name resolves to nothing")
        assertNull(registry.find(""), "and so does a blank one")
    }

    @Test
    fun aDuplicateNameIsRejectedAtConstruction() {
        val failure = assertFailsWith<IllegalArgumentException> {
            ToolRegistry(listOf(MapsSearchTool(), MapsSearchTool()))
        }
        assertTrue(failure.message.orEmpty().contains("duplicate"), failure.message.orEmpty())
    }

    @Test
    fun aNameThatIsNotNamespacedLowerSnakeCaseIsRejected() {
        listOf("maps", "Maps.Search", "maps search", "maps..search", "1maps.search")
            .forEach { bad ->
                assertFailsWith<IllegalArgumentException>("expected '$bad' to be refused") {
                    ToolRegistry(listOf(FakeTool(name = bad)))
                }
            }
    }

    @Test
    fun aToolWithoutADescriptionIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            ToolRegistry(listOf(FakeTool(name = "fake.tool", description = "   ")))
        }
    }

    @Test
    fun anArgumentNameThatIsNotLowerSnakeCaseIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            ToolRegistry(listOf(FakeTool(name = "fake.tool", args = listOf(FakeTool.arg("Query")))))
        }
    }

    @Test
    fun aDuplicateArgumentNameIsRejected() {
        assertFailsWith<IllegalArgumentException> {
            ToolRegistry(
                listOf(
                    FakeTool(
                        name = "fake.tool",
                        args = listOf(FakeTool.arg("query"), FakeTool.arg("query")),
                    ),
                ),
            )
        }
    }

    @Test
    fun theCatalogueRendersOneLinePerToolWithRequiredArgumentsFirst() {
        val registry = ToolRegistry(
            listOf(
                FakeTool(
                    name = "fake.tool",
                    description = "A scripted tool.",
                    args = listOf(
                        FakeTool.arg("optional_one", required = false),
                        FakeTool.arg("required_one"),
                    ),
                ),
            ),
        )

        assertEquals(
            "fake.tool(required_one:string, optional_one:string?) — A scripted tool. " +
                            "[optional_one: scripted argument; required_one: scripted argument]",
            registry.catalogue(),
        )
    }

    @Test
    fun theMapsCatalogueLineNamesTheToolAndItsRequiredArgument() {
        val line = ToolRegistry(listOf(MapsSearchTool())).catalogue()

        assertTrue(line.startsWith("maps.search(query:string) — "), line)
        assertTrue(line.contains("Search the maps application"), line)
    }

    @Test
    fun theDateHintFollowsTheDeclaredEpochArgumentAndNotTheToolName() {
        // What the model is told and what the validator accepts must be the same
        // set of tools, or a catalogue would advertise a conversion it withholds
        // — and the only thing the two of them can both read is the declaration.
        val dated = FakeTool(
            name = "reminders.create",
            args = listOf(FakeTool.arg("due_epoch_ms", ArgType.NUMBER)),
        )
        val undated = FakeTool(name = "notes.append", args = listOf(FakeTool.arg("text")))

        val lines = ToolRegistry(listOf(dated, undated)).catalogue().lines()

        assertTrue(lines[0].contains("ISO-8601"), lines[0])
        assertFalse(lines[1].contains("ISO-8601"), lines[1])
    }

    @Test
    fun theDateHintIsOnExactlyTheToolsThatDeclareAnEpochArgument() {
        val registry = ToolRegistry(
            listOf(
                CalendarListTool(), CalendarCreateTool(), CalendarUpdateTool(), CalendarDeleteTool(),
                MapsSearchTool(),
            ),
        )

        val dated = registry.all().filter { tool ->
            tool.args.any { it.name.endsWith("_epoch_ms") }
        }.map { it.name }

        assertEquals(
            listOf("calendar.create", "calendar.list", "calendar.update"),
            dated.sorted(),
            "delete carries no date and maps never did",
        )
        registry.all().forEach { tool ->
            val line = ToolRegistry.renderLine(tool)
            assertEquals(
                tool.name in dated,
                line.contains("ISO-8601"),
                "the catalogue must advertise the conversion for '$tool.name' exactly when the validator applies it",
            )
        }
    }

    @Test
    fun aRegistryDoesNotChangeWhenTheListItWasBuiltFromDoes() {
        val tools = mutableListOf<Tool>(MapsSearchTool())
        val registry = ToolRegistry(tools)

        tools += FakeTool(name = "fake.tool")

        assertEquals(1, registry.size, "the registry is immutable once built")
        assertFalse("fake.tool" in registry)
    }
}
