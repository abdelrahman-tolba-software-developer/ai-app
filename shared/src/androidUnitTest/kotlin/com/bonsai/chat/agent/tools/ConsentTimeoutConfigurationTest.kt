package com.bonsai.chat.agent.tools

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The consent wait is a declared property, asserted from the sources the app
 * ships.
 *
 * Both dispatch sites used to add two minutes for a permission dialog by matching
 * the tool's *name*. That rule lives in no catalogue and no declaration, so a new
 * tool that asks for a permission would silently get ten seconds and settle
 * `TIMEOUT` while the system dialog is still on screen — with the user's answer
 * then arriving to a step nobody is waiting on. The declared
 * [Tool.consentWaitMs] replaces that: this test walks every tool source and fails
 * when one asks the OS for a permission without saying how long it may wait for
 * the answer, and it fails if a dispatch site ever goes back to branching on a
 * name.
 *
 * The guard reads files, so it runs on the JVM unit-test variant only, like the
 * other configuration tests.
 */
class ConsentTimeoutConfigurationTest {

    private val toolsDir = File(repoRoot(), "shared/src/commonMain/kotlin/com/bonsai/chat/agent/tools")

    @Test
    fun everyToolThatAsksTheOsForAPermissionDeclaresTheConsentWait() {
        assertTrue(toolsDir.isDirectory, "the tools directory must exist at ${toolsDir.path}")
        val sources = toolsDir.listFiles { file -> file.isFile && file.name.endsWith(".kt") }.orEmpty()
        val asking = sources.filter { it.readText().contains("requestPermission(") }
        val declaring = sources.filter { it.readText().contains("override val consentWaitMs") }

        assertTrue(asking.isNotEmpty(), "the permission-asking tools must be found at all")
        val missing = asking.filterNot { it in declaring }.map { it.name }.sorted()
        assertTrue(
            missing.isEmpty(),
            "${missing.joinToString()} asks for a permission but declares no consentWaitMs, " +
                "so its dialog can be timed out mid-answer",
        )
    }

    @Test
    fun theConsentWaitIsMeasuredInOnePlace() {
        val code = source(COMMON_TOOL)

        assertTrue(
            code.contains("internal const val CONSENT_WAIT_MS: Long = 120_000L"),
            "the allowance has exactly one declared length",
        )
        // Only the files that *override* the declaration carry the wait; the
        // interface itself declares it and legitimately mentions the name.
        val declaring = toolsDir.listFiles { file -> file.isFile && file.name.endsWith(".kt") }
            .orEmpty()
            .filter { it.readText().contains("override val consentWaitMs") }
            .sortedBy { it.name }

        // The five that ask: contacts read, calendar read, and the three writes.
        assertEquals(
            listOf(
                "CalendarCreateTool.kt", "CalendarDeleteTool.kt", "CalendarListTool.kt",
                "CalendarUpdateTool.kt", "ContactsLookupTool.kt",
            ).sorted(),
            declaring.map { it.name },
            "exactly the permission-asking tools widen the bound",
        )
        declaring.forEach { file ->
            assertTrue(
                file.readText().contains("consentWaitMs: Long = CONSENT_WAIT_MS"),
                "${file.name} must reference the shared constant rather than repeat a literal",
            )
        }
    }

    @Test
    fun bothDispatchSitesBoundByTheDeclarationAndNotTheName() {
        listOf(AGENT_TURN, PLAN_ORCHESTRATOR).forEach { path ->
            val code = source(path)

            assertTrue(
                code.contains("tool.timeoutMs + tool.consentWaitMs"),
                "$path must bound a step by what the tool declares",
            )
            assertFalse(
                code.contains("permissionAllowance"),
                "$path must not keep a name-derived permission allowance",
            )
            assertFalse(
                code.contains("startsWith(\"calendar.\")"),
                "$path must not decide a timeout from a tool name",
            )
        }
    }

    // ---- helpers ------------------------------------------------------------

    private fun source(relative: String): String = File(repoRoot(), relative).readText()

    /** The repository root, found by walking up from wherever the test task runs. */
    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        var depth = 0
        while (dir != null && depth < 8) {
            if (File(dir, "shared/src/commonMain/kotlin").isDirectory) return dir
            dir = dir.parentFile
            depth++
        }
        error("could not locate the repository root from " + File("").absolutePath)
    }

    private companion object {
        const val COMMON_TOOL = "shared/src/commonMain/kotlin/com/bonsai/chat/agent/tools/Tool.kt"
        const val AGENT_TURN = "shared/src/commonMain/kotlin/com/bonsai/chat/agent/AgentTurn.kt"
        const val PLAN_ORCHESTRATOR =
            "shared/src/commonMain/kotlin/com/bonsai/chat/agent/plan/PlanOrchestrator.kt"
    }
}
