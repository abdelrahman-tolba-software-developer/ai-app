package com.bonsai.chat.agent.memory

import com.bonsai.chat.agent.AgentGate
import com.bonsai.chat.agent.testing.FakeLlmEngine
import com.bonsai.chat.chat.ChatRepository
import com.bonsai.chat.chat.ChatViewModel
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.search.NoopSearchProvider
import com.bonsai.chat.search.RagAugmentor
import com.bonsai.chat.settings.SettingsStore
import com.bonsai.chat.thinking.CotTags
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The memory pre-turn hook, asserted through the gate it is registered on.
 *
 * The two sentences this file exists to prove are the ticket's: a turn that is
 * not an explicit instruction stores nothing, and a turn made while the
 * assistant is off stores nothing — not because the hook decides so, but
 * because the gate never reaches it.
 */
class MemorySaveHookTest {

    // ---- off state --------------------------------------------------------

    @Test
    fun anOffStateTurnReachesNoParserAndWritesNothing() = runTest {
        val h = harness()
        h.gate.registerPreTurnHook(h.hook)

        h.gate.preTurn("remember that my manager is Ahmed")

        assertFalse(h.gate.isEnabled, "the fixture starts with the assistant off")
        assertNull(h.hook.lastOutcome.value, "the hook must not even be invoked while off")
        assertTrue(h.store.all().isEmpty())
        assertEquals(emptyList(), memoryFiles(h.fs), "an off-state turn writes no memory file")
        assertTrue(h.notices.isEmpty(), "and says nothing about memory")
    }

    @Test
    fun theWriteItselfIsAlsoBehindTheGate() {
        val h = harness()

        val outcome = h.hook.handle("remember that my manager is Ahmed")

        assertEquals(MemoryTurnOutcome.GateOff, outcome)
        assertTrue(h.store.all().isEmpty())
        assertEquals(emptyList(), memoryFiles(h.fs))
    }

    // ---- a turn that is not an instruction --------------------------------

    @Test
    fun aMessageThatIsNotAnInstructionStoresNothing() = runTest {
        val h = harness().enabled()

        val outcome = h.turn("Ahmed is my manager")

        assertEquals(MemoryTurnOutcome.NotACommand, outcome)
        assertTrue(h.store.all().isEmpty(), "only an explicit instruction may store a fact")
        assertEquals(emptyList(), memoryFiles(h.fs))
        assertTrue(h.notices.isEmpty(), "a plain chat turn says nothing about memory")
    }

    @Test
    fun anArabicMessageThatIsNotAnInstructionStoresNothing() = runTest {
        val h = harness().enabled()

        val outcome = h.turn("أحمد هو مديري")

        assertEquals(MemoryTurnOutcome.NotACommand, outcome)
        assertEquals(emptyList(), memoryFiles(h.fs))
    }

    // ---- an explicit instruction ------------------------------------------

    @Test
    fun anExplicitInstructionStoresAnItemWithCategoryProvenanceAndImportance() = runTest {
        val h = harness().enabled()

        val outcome = h.turn("Remember that my manager is Ahmed")

        assertTrue(outcome is MemoryTurnOutcome.Saved, "expected a save, got $outcome")
        val saved = outcome as MemoryTurnOutcome.Saved
        assertEquals(MemoryLanguage.ENGLISH, saved.language)
        assertEquals(1, saved.created.size)
        assertTrue(saved.merged.isEmpty())
        assertTrue(saved.failed.isEmpty())

        val item = saved.created.single()
        assertEquals("my manager is Ahmed", item.text)
        assertEquals(MemoryCategory.CONTACTS, item.category)
        assertEquals(MemoryProvenance.USER_EXPLICIT, item.provenance)
        assertEquals(MemoryItem.DEFAULT_IMPORTANCE, item.importance)

        assertEquals(listOf("${item.id}.json"), memoryFiles(h.fs))
        assertEquals(1, h.notices.size)
        assertTrue(h.notices.single().startsWith("Saved to memory"), h.notices.single())
    }

    @Test
    fun anArabicInstructionStoresTheSameKindOfItem() = runTest {
        val h = harness().enabled()

        val outcome = h.turn("تذكر أن مديري هو أحمد")

        assertTrue(outcome is MemoryTurnOutcome.Saved, "expected a save, got $outcome")
        val saved = outcome as MemoryTurnOutcome.Saved
        assertEquals(MemoryLanguage.ARABIC, saved.language)
        assertEquals(MemoryCategory.CONTACTS, saved.created.single().category)
        assertEquals(MemoryProvenance.USER_EXPLICIT, saved.created.single().provenance)
        assertEquals(1, memoryFiles(h.fs).size)
        assertTrue(h.notices.single().startsWith("تم الحفظ في الذاكرة"), h.notices.single())
    }

    @Test
    fun oneInstructionWithTwoFactsStoresTwoItems() = runTest {
        val h = harness().enabled()

        val outcome = h.turn(
            "Remember that my manager is Ahmed and I prefer contacting him through WhatsApp",
        )

        val saved = outcome as MemoryTurnOutcome.Saved
        assertEquals(2, saved.created.size)
        assertEquals(
            listOf(MemoryCategory.CONTACTS, MemoryCategory.USER_PROFILE),
            saved.created.map { it.category },
        )
        assertEquals(2, memoryFiles(h.fs).size)
    }

    @Test
    fun repeatingAnInstructionRefreshesTheItemInsteadOfAddingASecond() = runTest {
        val h = harness().enabled()

        h.turn("Remember that my manager is Ahmed")
        val second = h.turn("remember that my manager is Ahmed")

        val saved = second as MemoryTurnOutcome.Saved
        assertTrue(saved.created.isEmpty(), "a duplicate creates nothing")
        assertEquals(1, saved.merged.size, "it refreshes the item it already has")
        assertEquals(1, h.store.all().size)
        assertEquals(1, memoryFiles(h.fs).size)
        assertTrue(h.notices.last().startsWith("Already saved"), h.notices.last())
    }

    // ---- refusals ----------------------------------------------------------

    @Test
    fun aTokenShapedSecretIsRefusedInEnglishAndNothingIsWritten() = runTest {
        val h = harness().enabled()

        val outcome = h.turn("remember that my API key is sk-abcdef1234567890abcdef")

        assertTrue(outcome is MemoryTurnOutcome.Refused, "expected a refusal, got $outcome")
        val refused = outcome as MemoryTurnOutcome.Refused
        assertEquals(RefusalReason.SECRET, refused.reason)
        assertEquals(MemoryLanguage.ENGLISH, refused.language)
        assertTrue(refused.message.startsWith("That looks like a password"), refused.message)
        assertFalse(MemoryText.looksArabic(refused.message))
        assertEquals(emptyList(), memoryFiles(h.fs), "a refusal writes nothing")
        assertEquals(refused.message, h.notices.single(), "the user is told, in their own language")
    }

    @Test
    fun aTokenShapedSecretIsRefusedInArabicAndNothingIsWritten() = runTest {
        val h = harness().enabled()

        val outcome = h.turn("تذكر أن رمز الدخول هو Bearer abcdefghijklmnop")

        val refused = outcome as MemoryTurnOutcome.Refused
        assertEquals(RefusalReason.SECRET, refused.reason)
        assertEquals(MemoryLanguage.ARABIC, refused.language)
        assertTrue(MemoryText.looksArabic(refused.message), "an Arabic turn is refused in Arabic")
        assertTrue(refused.message.startsWith("يبدو أن هذا يحتوي على كلمة مرور"), refused.message)
        assertEquals(emptyList(), memoryFiles(h.fs))
    }

    @Test
    fun anUnresolvableInstructionIsRefusedInTheUsersLanguageAndNothingIsWritten() = runTest {
        val english = harness().enabled()
        val englishOutcome = english.turn("save this address") as MemoryTurnOutcome.Refused
        assertEquals(RefusalReason.UNRESOLVED, englishOutcome.reason)
        assertEquals(MemoryLanguage.ENGLISH, englishOutcome.language)
        assertTrue(englishOutcome.message.startsWith("I could not tell what to remember"))
        assertEquals(emptyList(), memoryFiles(english.fs))

        val arabic = harness().enabled()
        val arabicOutcome = arabic.turn("احفظ هذا العنوان") as MemoryTurnOutcome.Refused
        assertEquals(RefusalReason.UNRESOLVED, arabicOutcome.reason)
        assertEquals(MemoryLanguage.ARABIC, arabicOutcome.language)
        assertTrue(MemoryText.looksArabic(arabicOutcome.message))
        assertEquals(emptyList(), memoryFiles(arabic.fs))
    }

    // ---- end to end, through the real turn --------------------------------

    @Test
    fun anOffStateTurnWritesNothingBeyondItsConversation() = runTest {
        val h = turnHarness()

        turn(h, "remember that my manager is Ahmed")

        val written = snapshot(h.fs)
        assertTrue(written.isNotEmpty(), "the plain path still writes the conversation")
        assertTrue(
            written.keys.all { it.startsWith("$ROOT/conversations/") },
            "an off-state turn may write nothing but its own conversation: ${written.keys}",
        )
        assertTrue(h.store.all().isEmpty())
    }

    @Test
    fun anOnStateTurnStoresTheFactAndTellsTheUser() = runTest {
        val h = turnHarness()
        h.settings.save(h.settings.load().copy(agentEnabled = true))

        turn(h, "remember that my manager is Ahmed")

        assertEquals(1, h.store.all().size, "the fact is stored through the gate")
        assertEquals(MemoryCategory.CONTACTS, h.store.all().single().category)
        assertEquals(1, memoryFiles(h.fs).size)
        assertTrue(
            h.vm.state.value.agentNotice.orEmpty().startsWith("Saved to memory"),
            "the turn carries one honest line about what was stored",
        )
    }

    @Test
    fun anOnStateTurnThatIsNotAnInstructionStoresNothing() = runTest {
        val h = turnHarness()
        h.settings.save(h.settings.load().copy(agentEnabled = true))

        turn(h, "Ahmed is my manager")

        assertTrue(h.store.all().isEmpty())
        assertEquals(emptyList(), memoryFiles(h.fs))
        assertNull(h.vm.state.value.agentNotice, "a plain turn carries no memory line")
    }

    // ---- harness -----------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val settings: SettingsStore,
        val gate: AgentGate,
        val store: MemoryStore,
        val hook: MemorySaveHook,
        val notices: MutableList<String>,
    ) {
        fun enabled(): Harness {
            settings.save(settings.load().copy(agentEnabled = true))
            return this
        }

        /**
         * One turn through the real [com.bonsai.chat.agent.AgentPreTurnHook]
         * entry point, so the notice the user would see is produced too.
         */
        suspend fun turn(text: String): MemoryTurnOutcome {
            hook.onUserTurn(text)
            return hook.lastOutcome.value ?: error("the hook produced no outcome for \"$text\"")
        }
    }

    private fun harness(fs: FakeFileSystem = FakeFileSystem()): Harness {
        val settings = SettingsStore(fs, ROOT)
        val gate = AgentGate { settings.load() }
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val notices = mutableListOf<String>()
        val hook = MemorySaveHook(store, gate, onNotice = { notices += it })
        return Harness(fs, settings, gate, store, hook, notices)
    }

    private class TurnHarness(
        val fs: FakeFileSystem,
        val settings: SettingsStore,
        val engine: FakeLlmEngine,
        val gate: AgentGate,
        val store: MemoryStore,
        val vm: ChatViewModel,
    )

    private fun TestScope.turnHarness(fs: FakeFileSystem = FakeFileSystem()): TurnHarness {
        val settings = SettingsStore(fs, ROOT)
        val gate = AgentGate { settings.load() }
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val engine = FakeLlmEngine()
        val vm = ChatViewModel(
            engine = engine,
            chatRepo = ChatRepository(fs, ROOT),
            settingsStore = settings,
            rag = RagAugmentor(NoopSearchProvider),
            scope = this,
            ensureModelLoaded = { engine.loadModel("$ROOT/fake.gguf", ModelConfig()) },
            agentGate = gate,
        )
        gate.registerPreTurnHook(MemorySaveHook(store, gate, onNotice = { vm.postAgentNotice(it) }))
        return TurnHarness(fs, settings, engine, gate, store, vm)
    }

    private fun TestScope.turn(h: TurnHarness, text: String, answer: String = "Sure.") {
        h.engine.scriptText("${CotTags.THINK_CLOSE}\n$answer")
        h.vm.send(text)
        advanceUntilIdle()
    }

    private fun memoryFiles(fs: FileSystem): List<String> {
        val dir = "$ROOT/agent/memory".toPath()
        if (!fs.exists(dir)) return emptyList()
        return fs.list(dir).map { it.name }.sorted()
    }

    private fun snapshot(fs: FileSystem): Map<String, String> {
        val root = ROOT.toPath()
        if (!fs.exists(root)) return emptyMap()
        return fs.listRecursively(root)
            .filter { fs.metadataOrNull(it)?.isRegularFile == true }
            .associate { it.toString() to fs.read(it) { readUtf8() } }
    }

    private companion object {
        const val ROOT = "/models"
    }
}
