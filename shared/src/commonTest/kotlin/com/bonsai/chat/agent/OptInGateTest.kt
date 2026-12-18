package com.bonsai.chat.agent

import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.agent.testing.FakeMonotonicClock
import com.bonsai.chat.agent.testing.FakePlatformIntegrations
import com.bonsai.chat.agent.testing.FakeTool
import com.bonsai.chat.agent.tools.ToolContext
import com.bonsai.chat.chat.ChatRepository
import com.bonsai.chat.chat.ChatViewModel
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.search.NoopSearchProvider
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.settings.SettingsStore
import com.bonsai.chat.thinking.CotTags
import com.bonsai.chat.thinking.ReasoningLevel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The off state of the assistant, asserted as behaviour rather than as wiring:
 * what the model was shown, what was written to disk, what was invoked, and
 * that toggling the switch never touches stored data.
 *
 * The turn under test is the real [ChatViewModel] over a fake engine, so
 * "answered by the plain chat path" is checked against the prompt that was
 * actually recorded, not against a private field.
 */
class OptInGateTest {

    // ---- a fresh settings file is off ------------------------------------

    @Test
    fun freshSettingsFileKeepsTheAssistantOff() {
        val fs = FakeFileSystem()
        val store = SettingsStore(fs, ROOT)

        assertFalse(store.load().agentEnabled, "a missing settings file must not enable the assistant")

        fs.createDirectories(ROOT.toPath())
        fs.write("$ROOT/settings.json".toPath()) { writeUtf8("""{"activeModelId":"BONSAI_4B"}""") }
        assertFalse(store.load().agentEnabled, "a settings file without the field must read as off")

        store.save(store.load().copy(agentEnabled = true))
        assertTrue(store.load().agentEnabled, "an explicit opt-in persists")
    }

    // ---- the off-state prompt --------------------------------------------

    @Test
    fun offTurnPromptCarriesNoToolCatalogueMemoryBlockOrPlanStateBlock() = runTest {
        val h = harness()
        val spy = Spy().also { it.registerOn(h.gate) }

        turn(h, "call Ahmed")

        val recorded = h.engine.turns.single()
        assertEquals(PLAIN_SYSTEM_PROMPT, recorded.systemPrompt, "the off-state system prompt is the plain one")
        assertEquals(0, spy.blockRenders, "no agent block may even be asked to render while off")
        assertFalse(recorded.prompt.contains(TOOL_CATALOGUE), "no tool catalogue in an off-state prompt")
        assertFalse(recorded.prompt.contains(MEMORY_BLOCK), "no memory block in an off-state prompt")
        assertFalse(recorded.prompt.contains(PLAN_STATE_BLOCK), "no plan state block in an off-state prompt")
        assertFalse(recorded.prompt.contains(FakeLlmEngine.OPENER), "no tool-call frame instruction while off")
    }

    @Test
    fun offTurnIsThePlainChatPathWithTheLevelsOwnParameters() = runTest {
        val h = harness()

        turn(h, "remember that my manager is Ahmed", answer = "Noted.")

        val recorded = h.engine.turns.single()
        assertEquals(
            ReasoningLevel.STANDARD.toTurnParams(),
            recorded.params,
            "no assistantPrefix, stopTags or decoding override while the assistant is off",
        )
        val last = h.vm.state.value.conversation?.messages?.last()
        assertEquals("Noted.", last?.content, "the plain path still persists the answer")
    }

    // ---- nothing agentic runs or is created ------------------------------

    @Test
    fun offTurnRunsNoParserCreatesNothingAndInvokesNoTool() = runTest {
        val h = harness()
        val spy = Spy().also { it.registerOn(h.gate) }

        turn(h, "remember that my manager is Ahmed")

        assertEquals(0, spy.preTurnRuns, "neither command parser may run while the assistant is off")
        assertTrue(spy.plansCreated.isEmpty(), "no plan is created")
        assertTrue(spy.plansResumed.isEmpty(), "no plan is resumed")
        assertTrue(spy.memoriesWritten.isEmpty(), "no memory write")
        assertTrue(spy.schedulesArmed.isEmpty(), "no agent trigger is armed")
        assertTrue(spy.briefingRows.isEmpty(), "no plan or schedule row is produced")
        assertEquals(0, spy.tool.callCount, "no tool is invoked")
        assertTrue(spy.integrations.permissionProbes.isEmpty(), "no permission is probed")
        assertTrue(spy.integrations.contactQueries.isEmpty(), "no contact lookup is made")
    }

    @Test
    fun gateRefusesEveryWrappedEntryPointWhileOff() = runTest {
        val h = harness()

        assertFalse(h.gate.isEnabled)
        assertEquals(AgentDecision.Off, h.gate.run("orchestrator.create") { "created" })
        assertEquals(AgentDecision.Off, h.gate.runSuspending("orchestrator.dispatch") { "dispatched" })
        assertEquals(emptyList(), h.gate.promptBlocks())
    }

    @Test
    fun offTurnWritesNothingBeyondTheConversationItself() = runTest {
        val h = harness()

        turn(h, "call Ahmed")

        val written = snapshot(h.fs)
        assertTrue(written.isNotEmpty(), "the plain path still writes the conversation")
        assertTrue(
            written.keys.all { it.startsWith("$ROOT/conversations/") },
            "an off-state turn may write nothing but its own conversation: $written",
        )
    }

    // ---- the one honest line ---------------------------------------------

    @Test
    fun anEngagedOffTurnCarriesOneHonestLineInFlightThatIsNeitherPromptedNorStored() = runTest {
        val h = harness()
        // The honest line exists for a user who has engaged with the assistant
        // before, so they never mistake a plain answer for an agentic one (spec
        // req. 76). Mark this user as having engaged.
        h.store.save(h.store.load().copy(agentEverEnabled = true))
        h.vm.refreshSettings()

        h.engine.scriptText("${CotTags.THINK_CLOSE}\nI can only chat.")
        h.vm.send("call Ahmed")
        // Posted with the turn while it is in flight...
        assertEquals(AgentGate.OFF_NOTICE, h.vm.state.value.agentNotice)
        assertTrue(h.vm.state.value.agentNotice.orEmpty().contains("Settings"), "the line says how to enable it")
        advanceUntilIdle()
        // ...and cleared when the turn settles, so it never lingers as a
        // persistent line under the composer on every later message.
        assertNull(h.vm.state.value.agentNotice, "the off-state line is transient, cleared at settle")

        assertFalse(
            h.engine.turns.single().prompt.contains(AgentGate.OFF_NOTICE),
            "the line is shown to the user, never rendered into a prompt",
        )
        val id = h.vm.state.value.conversation?.id.orEmpty()
        val stored = h.fs.read("$ROOT/conversations/$id.json".toPath()) { readUtf8() }
        assertFalse(stored.contains("assistant is off"), "the line is not persisted onto the message")
    }

    @Test
    fun aNeverEngagedOffTurnCarriesNoLineAtAll() = runTest {
        val h = harness()
        // A fresh settings file has never turned the assistant on. Such a user —
        // including everyone upgrading from a build that had no assistant — is not
        // told about a feature they never asked for on every single message. This
        // is the regression the engagement gate removes.
        assertFalse(h.store.load().agentEverEnabled, "a fresh user has never engaged")

        turn(h, "call Ahmed", answer = "I can only chat.")

        assertNull(h.vm.state.value.agentNotice, "a never-engaged user sees no off-state line")
        assertEquals("I can only chat.", h.vm.state.value.conversation?.messages?.last()?.content)
    }

    // ---- turning it on ---------------------------------------------------

    @Test
    fun switchingOnTakesEffectOnTheNextTurn() = runTest {
        val h = harness()
        val spy = Spy().also { it.registerOn(h.gate) }

        turn(h, "hello")
        assertEquals(0, spy.blockRenders, "still off for this turn")

        val before = snapshot(h.fs) - "$ROOT/settings.json"
        h.store.save(h.store.load().copy(agentEnabled = true))

        assertTrue(h.gate.isEnabled)
        assertEquals(0, spy.tool.callCount)
        assertTrue(spy.integrations.permissionProbes.isEmpty(), "turning it on requests no permission")
        assertEquals(before, snapshot(h.fs) - "$ROOT/settings.json", "turning it on creates no file")

        turn(h, "call Ahmed")
        assertEquals(1, spy.blockRenders, "the next turn renders the agent blocks")
        assertEquals(1, spy.preTurnRuns, "the next turn runs the pre-turn hook")
        assertTrue(h.engine.turns.last().systemPrompt.orEmpty().contains(TOOL_CATALOGUE))
        assertNull(h.vm.state.value.agentNotice, "no off-state line once the assistant is on")
    }

    @Test
    fun enablingPreloadsNothingAndRequestsNoPermission() = runTest {
        val h = harness()
        val spy = Spy().also { it.registerOn(h.gate) }
        val before = snapshot(h.fs)

        h.store.save(h.store.load().copy(agentEnabled = true))

        assertTrue(h.gate.isEnabled)
        assertTrue(h.engine.loadedPaths.isEmpty(), "turning it on preloads no model")
        assertFalse(h.engine.isLoaded, "turning it on warms nothing")
        assertEquals(0, spy.tool.callCount, "turning it on invokes no tool")
        assertTrue(spy.integrations.permissionProbes.isEmpty(), "turning it on requests no permission")
        assertTrue(spy.integrations.contactQueries.isEmpty(), "turning it on reads no data")
        assertEquals(before, snapshot(h.fs) - "$ROOT/settings.json", "the switch writes its flag and nothing else")
    }

    // ---- toggling never touches stored data ------------------------------

    @Test
    fun togglingOffAndOnLeavesEveryStoredAgentFileUntouched() {
        val fs = FakeFileSystem()
        val store = SettingsStore(fs, ROOT)
        fs.createDirectories("$ROOT/agent".toPath())
        val seeded = mapOf(
            "$ROOT/agent/plans.json" to """{"plans":[{"id":"p1","status":"RUNNING"}]}""",
            "$ROOT/agent/memory.json" to """{"items":[{"text":"my manager is Ahmed"}]}""",
            "$ROOT/agent/receipts.json" to """{"receipts":[{"key":"k1"}]}""",
            "$ROOT/agent/grants.json" to """{"grants":[{"tool":"dialer.call"}]}""",
            "$ROOT/agent/schedules.json" to """{"schedules":[{"id":"s1","mode":"REMINDER"}]}""",
        )
        seeded.forEach { (path, body) -> fs.write(path.toPath()) { writeUtf8(body) } }
        store.save(store.load())

        val before = snapshot(fs) - "$ROOT/settings.json"
        assertEquals(seeded, before, "the fixture is on disk before the switch moves")

        store.save(store.load().copy(agentEnabled = true))
        store.save(store.load().copy(agentEnabled = false))

        assertFalse(store.load().agentEnabled)
        assertEquals(before, snapshot(fs) - "$ROOT/settings.json", "toggling must not mutate or delete stored data")
    }

    // ---- harness ---------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val store: SettingsStore,
        val engine: FakeLlmEngine,
        val gate: AgentGate,
        val vm: ChatViewModel,
    )

    private fun TestScope.harness(fs: FakeFileSystem = FakeFileSystem()): Harness {
        val store = SettingsStore(fs, ROOT)
        val repo = ChatRepository(fs, ROOT)
        val engine = FakeLlmEngine()
        val gate = AgentGate { store.load() }
        val vm = ChatViewModel(
            engine = engine,
            chatRepo = repo,
            settingsStore = store,
            rag = RagAugmentor(NoopSearchProvider),
            // The test scope itself, not `backgroundScope`: a turn launched on
            // the background scope is not driven by `advanceUntilIdle()`, so the
            // turn under test would never reach the engine.
            scope = this,
            ensureModelLoaded = { engine.loadModel("$ROOT/fake.gguf", ModelConfig()) },
            agentGate = gate,
        )
        return Harness(fs, store, engine, gate, vm)
    }

    /** One scripted user turn, run to completion. */
    private fun TestScope.turn(h: Harness, text: String, answer: String = "Sure.") {
        // The default Reasoning Level prefills an open think block, so a
        // scripted turn closes it before the answer; otherwise the partitioner
        // files the whole stream as thinking and the saved answer is blank.
        h.engine.scriptText("${CotTags.THINK_CLOSE}\n$answer")
        h.vm.send(text)
        advanceUntilIdle()
    }

    /**
     * Everything a later ticket will hang off the gate, registered the way those
     * tickets will register it — so "off means none of it ran" is asserted
     * against the real seam rather than against a stubbed call site.
     */
    private class Spy {
        val tool = FakeTool()
        val integrations = FakePlatformIntegrations()
        val clock = FakeMonotonicClock()

        var blockRenders = 0
        var preTurnRuns = 0
        val plansCreated = mutableListOf<String>()
        val plansResumed = mutableListOf<String>()
        val memoriesWritten = mutableListOf<String>()
        val schedulesArmed = mutableListOf<String>()
        val briefingRows = mutableListOf<String>()

        fun registerOn(gate: AgentGate) {
            gate.registerPromptBlock(
                object : AgentPromptBlock {
                    override val id = "agent-blocks"
                    override suspend fun render(): String {
                        blockRenders++
                        return listOf(TOOL_CATALOGUE, MEMORY_BLOCK, PLAN_STATE_BLOCK).joinToString("\n")
                    }
                },
            )
            gate.registerPreTurnHook { text ->
                preTurnRuns++
                gate.run("orchestrator.create") { plansCreated += text }
                gate.run("orchestrator.resume") { plansResumed += text }
                gate.run("memory.write") { memoriesWritten += text }
                gate.run("schedule.arm") { schedulesArmed += text }
                gate.run("briefing.rows") { briefingRows += text }
                gate.runSuspending("orchestrator.dispatch") {
                    tool.execute(
                        JsonObject(emptyMap()),
                        ToolContext("plan-1", "step-1", "key-1", clock, integrations),
                    )
                }
            }
        }
    }

    private companion object {
        const val ROOT = "/models"
        const val PLAIN_SYSTEM_PROMPT = "You are Bonsai, a helpful on-device assistant."
        const val TOOL_CATALOGUE = "## TOOLS\ncontacts.lookup(query:string) — look a contact up"
        const val MEMORY_BLOCK = "## MEMORY\n- my manager is Ahmed"
        const val PLAN_STATE_BLOCK = "## PLAN STATE\nno active plan"

        /** Every regular file under [ROOT], mapped to its bytes-as-text. */
        fun snapshot(fs: FileSystem): Map<String, String> {
            val root = ROOT.toPath()
            if (!fs.exists(root)) return emptyMap()
            return fs.listRecursively(root)
                .filter { fs.metadataOrNull(it)?.isRegularFile == true }
                .associate { it.toString() to fs.read(it) { readUtf8() } }
        }
    }
}
