package com.bonsai.chat.agent.tools

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The catalogue wiring, guarded at the source because a missing registration is
 * invisible to every other test in the build.
 *
 * [ToolRegistry] renders one line per registered tool, and the Agent Turn can only
 * choose a name it was shown. So a tool that is implemented, honest, tested and
 * never added to `AppGraph`'s list ships as dead code: no dispatch fails, no
 * sentence reads wrong, and every test in this suite stays green. The catalogue is
 * therefore the one place where "the feature exists" and "the feature can be
 * reached" are different claims, and only a source check can tell them apart.
 *
 * The same check catches the inverse mistake: registering a tool by its
 * fully-qualified name instead of an import. That compiles and runs, and it reads
 * unlike every other construction in the composition root, so the next person
 * copying the surrounding style adds an inconsistency rather than an import.
 *
 * This is a configuration check, not a behavioural one. It reads files, so it runs
 * on the JVM unit-test variant only.
 */
class ToolRegistrationGuardTest {

    @Test
    fun everyConcreteToolIsConstructedInAppGraph() {
        val appGraph = source(APP_GRAPH)
        val tools = concreteToolNames()

        assertTrue(tools.isNotEmpty(), "$TOOLS_DIR must declare tools for this guard to mean anything")
        tools.forEach { name ->
            assertTrue(
                appGraph.contains("$name()"),
                "$name exists but is never constructed in $APP_GRAPH, so the model is never shown it",
            )
        }
    }

    @Test
    fun eachToolIsRegisteredOnceAndByItsImportedName() {
        val appGraph = source(APP_GRAPH)

        concreteToolNames().forEach { name ->
            assertEquals(
                1,
                plainConstructions(appGraph, name),
                "$name must be constructed exactly once, by its imported short name, in $APP_GRAPH",
            )
            assertTrue(
                appGraph.contains("import com.bonsai.chat.agent.tools.$name\n"),
                "$name is registered through an import, so $APP_GRAPH has to declare it",
            )
        }
    }

    // ---- the shipped sources, read directly --------------------------------

    @Test
    fun everyToolImplementationCarriesTheNameThisGuardCollects() {
        // Both checks above collect `class XTool`. A tool named without the suffix
        // would therefore be invisible here, which is exactly the case a guard has
        // to refuse, so the naming convention itself is asserted rather than
        // assumed.
        val implementation = Regex("^class (\\w+)[^\\n]*: (Tool|ComposeTool)\\b", RegexOption.MULTILINE)
        val names = toolSources().flatMap { file ->
            implementation.findAll(file.readText()).map { it.groupValues[1] }.toList()
        }

        assertTrue(names.isNotEmpty(), "$TOOLS_DIR declares no Tool implementations")
        names.forEach { name ->
            assertTrue(
                name.endsWith("Tool"),
                "$name implements Tool without the Tool suffix, so the guards above skip it",
            )
        }
    }

    /** The Kotlin sources that hold the shipped tools. */
    private fun toolSources(): List<File> {
        val dir = File(repoRoot(), TOOLS_DIR)
        val files = dir.listFiles { file -> file.extension == "kt" }.orEmpty().sortedBy { it.name }
        assertTrue(files.isNotEmpty(), "$TOOLS_DIR has no Kotlin sources")
        return files
    }

    /**
     * Every concrete `class XTool` under [TOOLS_DIR], in file order. An abstract
     * base — `ComposeTool`, which the compose hand-offs share — declares itself
     * with `abstract class` and is deliberately not collected: it is a reusable
     * implementation, not a catalogue entry.
     */
    private fun concreteToolNames(): List<String> {
        val declaration = Regex("^class ([A-Za-z0-9_]+Tool)\\b", RegexOption.MULTILINE)
        return toolSources().flatMap { file ->
            declaration.findAll(file.readText()).map { it.groupValues[1] }.toList()
        }
    }

    /** How many times `NAME()` is written plainly, that is, not through a dot. */
    private fun plainConstructions(text: String, name: String): Int {
        val call = "$name()"
        var count = 0
        var index = text.indexOf(call)
        while (index >= 0) {
            if (text.getOrNull(index - 1) != '.') count++
            index = text.indexOf(call, index + call.length)
        }
        return count
    }

    private fun source(relative: String): String {
        val file = File(repoRoot(), relative)
        assertTrue(file.isFile, "missing source file: $relative")
        return file.readText()
    }

    /** The repository root, found by walking up from wherever the test task runs. */
    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        var depth = 0
        while (dir != null && depth < 8) {
            if (File(dir, "shared/src/iosMain/kotlin").isDirectory) return dir
            dir = dir.parentFile
            depth++
        }
        error("could not locate the repository root from " + File("").absolutePath)
    }

    private companion object {
        const val APP_GRAPH = "shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt"
        const val TOOLS_DIR = "shared/src/commonMain/kotlin/com/bonsai/chat/agent/tools"
    }
}
