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
 * The forget pre-turn hook, asserted through the gate it is registered on.
 *
 * The sentences this file exists to prove are the ticket's: several matches
 * delete nothing until the user picks, no match says so in the language the
 * user wrote in, a tombstone is never an erasure, and an off-state turn
 * forgets nothing and supersedes nothing.
 */
class MemoryForgetHookTest {

    // ---- off state --------------------------------------------------------

    @Test
    fun anOffStateTurnReachesNoParserAndForgetsNothing() = runTest {
        val h = harness()
        h.store.save(request(A, MemoryCategory.CONTACTS))
        h.gate.registerPreTurnHook(h.hook)

        h.gate.preTurn("forget what I told you about my manager")

        assertFalse(h.gate.isEnabled, "the fixture starts with the assistant off")
        assertNull(h.hook.lastOutcome.value, "the hook must not even be invoked while off")
        assertEquals(1, h.store.live().size)
        assertTrue(h.store.tombstoned().isEmpty())
        assertTrue(h.notices.isEmpty(), "and says nothing about memory")
    }

    @Test
    fun theTombstoneItselfIsAlsoBehindTheGate() {
        val h = harness()
        h.store.save(request(A, MemoryCategory.CONTACTS))

        val outcome = h.hook.handle("forget what I told you about my manager")

        assertEquals(MemoryForgetOutcome.GateOff, outcome)
        assertEquals(1, h.store.live().size, "an off-state turn tombstones nothing")
        assertTrue(h.store.tombstoned().isEmpty())
        assertEquals(1, memoryFiles(h.fs).size, "and rewrites no file")
    }

    @Test
    fun anOffStateTurnSupersedesNothing() {
        val h = harness()
        val saveHook = MemorySaveHook(h.store, h.gate)
        h.store.save(request(A, MemoryCategory.CONTACTS))

        val outcome = saveHook.handle("remember that my manager is Sara")

        assertEquals(MemoryTurnOutcome.GateOff, outcome)
        assertEquals(listOf(A), h.store.live().map { it.text }, "the stored fact is untouched")
        assertTrue(h.store.superseded().isEmpty())
        assertEquals(1, memoryFiles(h.fs).size)
    }

    // ---- exactly one match ------------------------------------------------

    @Test
    fun aSingleMatchIsTombstonedRatherThanErased() = runTest {
        val h = harness().enabled()
        h.store.save(request(A, MemoryCategory.CONTACTS))

        val outcome = h.turn("Forget what I told you about my manager")

        assertTrue(outcome is MemoryForgetOutcome.Tombstoned, "expected a tombstone, got $outcome")
        val tombstoned = outcome as MemoryForgetOutcome.Tombstoned
        assertEquals(MemoryLanguage.ENGLISH, tombstoned.language)
        assertEquals(A, tombstoned.item.text)

        assertTrue(h.store.live().isEmpty(), "it leaves retrieval")
        assertEquals(listOf(A), h.store.tombstoned().map { it.text }, "and stays recoverable")
        assertEquals(1, memoryFiles(h.fs).size, "the file is still on disk")
        assertEquals(1, h.notices.size)
        assertTrue(h.notices.single().startsWith("Removed from memory"), h.notices.single())
        assertTrue(h.notices.single().contains("30 days"), "the user is told it is recoverable")
    }

    @Test
    fun anArabicForgetTombstonesTheSameWayAndAnswersInArabic() = runTest {
        val h = harness().enabled()
        h.store.save(request(AR, MemoryCategory.CONTACTS))

        val outcome = h.turn("انسَ ما أخبرتك عن مديري")

        assertTrue(outcome is MemoryForgetOutcome.Tombstoned, "expected a tombstone, got $outcome")
        assertEquals(MemoryLanguage.ARABIC, (outcome as MemoryForgetOutcome.Tombstoned).language)
        assertTrue(h.store.live().isEmpty())
        assertEquals(1, h.store.tombstoned().size)
        assertTrue(MemoryText.looksArabic(h.notices.single()), h.notices.single())
    }

    // ---- several matches delete nothing until the user picks ---------------

    @Test
    fun severalMatchesParkTheTurnAndDeleteNothing() = runTest {
        val h = harness().enabled()
        h.store.save(request(A, MemoryCategory.CONTACTS))
        h.store.save(request(B, MemoryCategory.CONTACTS))

        val outcome = h.turn("Forget what I told you about my manager")

        assertTrue(outcome is MemoryForgetOutcome.NeedsChoice, "expected a parked turn, got $outcome")
        val parked = outcome as MemoryForgetOutcome.NeedsChoice
        assertEquals(listOf(A, B), parked.pending.candidates.map { it.text })
        assertEquals(listOf(1, 2), parked.pending.candidates.map { it.ordinal })

        assertEquals(2, h.store.live().size, "nothing was removed")
        assertTrue(h.store.tombstoned().isEmpty())
        assertEquals(2, memoryFiles(h.fs).size)
        assertTrue(h.notices.single().contains(A), "the list names what it found")
        assertTrue(h.notices.single().contains(B))
    }

    @Test
    fun theUserPicksAndExactlyThatItemIsTombstoned() = runTest {
        val h = harness().enabled()
        h.store.save(request(A, MemoryCategory.CONTACTS))
        h.store.save(request(B, MemoryCategory.CONTACTS))
        h.turn("Forget what I told you about my manager")

        val outcome = h.turn("2")

        assertTrue(outcome is MemoryForgetOutcome.Tombstoned, "expected a tombstone, got $outcome")
        assertEquals(B, (outcome as MemoryForgetOutcome.Tombstoned).item.text)
        assertEquals(listOf(A), h.store.live().map { it.text }, "the other one is untouched")
        assertEquals(listOf(B), h.store.tombstoned().map { it.text })
        assertNull(h.hook.pending.value, "the decision is spent once it is answered")
    }

    @Test
    fun aPickMayComeInTheOtherLanguage() = runTest {
        val h = harness().enabled()
        h.store.save(request(A, MemoryCategory.CONTACTS))
        h.store.save(request(B, MemoryCategory.CONTACTS))
        h.turn("Forget what I told you about my manager")

        val outcome = h.turn("الثاني")

        assertTrue(outcome is MemoryForgetOutcome.Tombstoned, "expected a tombstone, got $outcome")
        val tombstoned = outcome as MemoryForgetOutcome.Tombstoned
        assertEquals(MemoryLanguage.ARABIC, tombstoned.language, "the answer is read in the user's language")
        assertEquals(B, tombstoned.item.text)
        assertEquals(listOf(A), h.store.live().map { it.text })
    }

    @Test
    fun aPickMayNameTheItemByItsOwnWords() = runTest {
        val h = harness().enabled()
        h.store.save(request(A, MemoryCategory.CONTACTS))
        h.store.save(request(B, MemoryCategory.CONTACTS))
        h.turn("Forget what I told you about my manager")

        val outcome = h.turn("Sara")

        assertTrue(outcome is MemoryForgetOutcome.Tombstoned, "expected a tombstone, got $outcome")
        assertEquals(B, (outcome as MemoryForgetOutcome.Tombstoned).item.text)
    }

    @Test
    fun aPickThatNamesNothingOnTheListRemovesNothingAndStaysParked() = runTest {
        val h = harness().enabled()
        h.store.save(request(A, MemoryCategory.CONTACTS))
        h.store.save(request(B, MemoryCategory.CONTACTS))
        h.turn("Forget what I told you about my manager")

        val outcome = h.turn("9")

        assertTrue(outcome is MemoryForgetOutcome.PickUnresolved, "expected an unresolved pick, got $outcome")
        assertEquals(2, h.store.live().size, "nothing was removed")
        assertTrue(h.store.tombstoned().isEmpty())
        assertEquals(2, h.hook.pending.value?.candidates?.size, "the decision is still open")
    }

    @Test
    fun anOrdinaryTurnWhileParkedExpiresTheDecisionAndDeletesNothing() = runTest {
        val h = harness().enabled()
        h.store.save(request(A, MemoryCategory.CONTACTS))
        h.store.save(request(B, MemoryCategory.CONTACTS))
        h.turn("Forget what I told you about my manager")

        val outcome = h.turn("what is the weather like today")

        assertEquals(MemoryForgetOutcome.NotACommand, outcome)
        assertNull(h.hook.pending.value, "an ordinary turn drops the parked question")
        assertEquals(2, h.store.live().size, "and drops nothing else")
        assertTrue(h.store.tombstoned().isEmpty())
    }

    // ---- no match says so --------------------------------------------------

    @Test
    fun noMatchSaysSoInTheLanguageTheUserWroteIn() = runTest {
        val english = harness().enabled()
        english.store.save(request(A, MemoryCategory.CONTACTS))
        val englishOutcome = english.turn("Forget what I told you about my passport")

        assertTrue(
            englishOutcome is MemoryForgetOutcome.NothingSaved,
            "expected an honest no-match, got $englishOutcome",
        )
        val englishNothing = englishOutcome as MemoryForgetOutcome.NothingSaved
        assertEquals(MemoryLanguage.ENGLISH, englishNothing.language)
        assertEquals("my passport", englishNothing.query)
        assertFalse(MemoryText.looksArabic(english.notices.single()), english.notices.single())
        assertTrue(english.notices.single().contains("my passport"), "it quotes the user's own words")
        assertEquals(1, english.store.live().size, "nothing was removed")

        val arabic = harness().enabled()
        arabic.store.save(request(AR, MemoryCategory.CONTACTS))
        val arabicOutcome = arabic.turn("انسَ ما أخبرتك عن جواز سفري")

        assertTrue(
            arabicOutcome is MemoryForgetOutcome.NothingSaved,
            "expected an honest no-match, got $arabicOutcome",
        )
        assertEquals(MemoryLanguage.ARABIC, (arabicOutcome as MemoryForgetOutcome.NothingSaved).language)
        assertTrue(MemoryText.looksArabic(arabic.notices.single()), arabic.notices.single())
        assertEquals(1, arabic.store.live().size)
    }

    @Test
    fun aForgetThatNamesNothingIsRefusedInTheUsersLanguageAndRemovesNothing() = runTest {
        val english = harness().enabled()
        english.store.save(request(A, MemoryCategory.CONTACTS))
        val englishOutcome = english.turn("forget about it") as MemoryForgetOutcome.Refused
        assertEquals(RefusalReason.UNRESOLVED_FORGET, englishOutcome.reason)
        assertEquals(MemoryLanguage.ENGLISH, englishOutcome.language)
        assertFalse(MemoryText.looksArabic(englishOutcome.message))
        assertEquals(1, english.store.live().size, "a refusal removes nothing")

        val arabic = harness().enabled()
        arabic.store.save(request(AR, MemoryCategory.CONTACTS))
        val arabicOutcome = arabic.turn("انس هذا") as MemoryForgetOutcome.Refused
        assertEquals(RefusalReason.UNRESOLVED_FORGET, arabicOutcome.reason)
        assertEquals(MemoryLanguage.ARABIC, arabicOutcome.language)
        assertTrue(MemoryText.looksArabic(arabicOutcome.message))
        assertEquals(1, arabic.store.live().size)
    }

    // ---- the two hooks share the gate without overlapping ------------------

    @Test
    fun aSaveInstructionIsLeftToTheSaveHook() = runTest {
        val h = harness().enabled()
        val saveHook = MemorySaveHook(h.store, h.gate)

        val outcome = h.hook.handle("Remember that my manager is Ahmed")

        assertEquals(MemoryForgetOutcome.NotACommand, outcome)
        assertTrue(h.store.all().isEmpty(), "the forget hook writes nothing for a save")
        assertTrue(saveHook.handle("Remember that my manager is Ahmed") is MemoryTurnOutcome.Saved)
        assertEquals(1, h.store.live().size)
    }

    @Test
    fun aCorrectionSupersedesInsteadOfDuplicating() = runTest {
        val h = harness().enabled()
        val saveHook = MemorySaveHook(h.store, h.gate)

        saveHook.handle("Remember that my manager is Ahmed")
        val outcome = saveHook.handle("Remember that my manager is Sara")

        assertTrue(outcome is MemoryTurnOutcome.Saved, "expected a save, got $outcome")
        val saved = outcome as MemoryTurnOutcome.Saved
        assertEquals(1, saved.superseded.size)
        assertEquals(1, saved.replaced.size)
        assertEquals(A, saved.replaced.single().text)

        assertEquals(listOf("my manager is Sara"), h.store.live().map { it.text })
        assertEquals(listOf(A), h.store.superseded().map { it.text })
        assertEquals(2, memoryFiles(h.fs).size, "the replaced version is still on disk")
    }

    // ---- end to end, through the real turn --------------------------------

    @Test
    fun anOnStateTurnTombstonesAndTellsTheUser() = runTest {
        val h = turnHarness()
        h.settings.save(h.settings.load().copy(agentEnabled = true))
        turn(h, "remember that my manager is Ahmed")

        turn(h, "forget what I told you about my manager")

        assertTrue(h.store.live().isEmpty())
        assertEquals(1, h.store.tombstoned().size)
        assertEquals(1, memoryFiles(h.fs).size, "the file was never deleted")
        assertTrue(
            h.vm.state.value.agentNotice.orEmpty().startsWith("Removed from memory"),
            h.vm.state.value.agentNotice.orEmpty(),
        )
    }

    @Test
    fun anOffStateTurnForgetsNothingAndLeavesTheStoredFactAlone() = runTest {
        val h = turnHarness()
        h.settings.save(h.settings.load().copy(agentEnabled = true))
        turn(h, "remember that my manager is Ahmed")
        h.settings.save(h.settings.load().copy(agentEnabled = false))

        turn(h, "forget what I told you about my manager")

        assertEquals(1, h.store.live().size, "the stored fact survives an off-state turn")
        assertTrue(h.store.tombstoned().isEmpty())
        assertTrue(h.store.superseded().isEmpty())
        // W3 changed this assertion. It used to expect the off-state line to be
        // sitting under the composer after the turn settled. That line is now
        // transient (cleared when the turn settles) and engagement-gated (this
        // harness turns the assistant on with a direct settings write, never
        // through AppGraph.setAgentEnabled, so it never records agentEverEnabled):
        // after an off-state turn settles no line lingers. The forget hook doing
        // nothing while off — the point of this test — is the three store
        // assertions above; OptInGateTest owns the in-flight honest-line behaviour.
        assertNull(h.vm.state.value.agentNotice)
    }

    // ---- harness -----------------------------------------------------------

    private class Harness(
        val fs: FakeFileSystem,
        val settings: SettingsStore,
        val gate: AgentGate,
        val store: MemoryStore,
        val hook: MemoryForgetHook,
        val notices: MutableList<String>,
    ) {
        fun enabled(): Harness {
            settings.save(settings.load().copy(agentEnabled = true))
            return this
        }

        /** One turn through the real pre-turn entry point, so the notice is produced too. */
        suspend fun turn(text: String): MemoryForgetOutcome {
            hook.onUserTurn(text)
            return hook.lastOutcome.value ?: error("the hook produced no outcome for \"$text\"")
        }
    }

    private fun harness(fs: FakeFileSystem = FakeFileSystem()): Harness {
        val settings = SettingsStore(fs, ROOT)
        val gate = AgentGate { settings.load() }
        val store = MemoryStore(fs, ROOT) { 1_000L }
        val notices = mutableListOf<String>()
        val hook = MemoryForgetHook(
            store = store,
            gate = gate,
            nowMs = { 1_000L },
            onNotice = { notices += it },
        )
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
        gate.registerPreTurnHook(
            MemoryForgetHook(store, gate, nowMs = { 1_000L }, onNotice = { vm.postAgentNotice(it) }),
        )
        return TurnHarness(fs, settings, engine, gate, store, vm)
    }

    private fun TestScope.turn(h: TurnHarness, text: String, answer: String = "Sure.") {
        h.engine.scriptText("${CotTags.THINK_CLOSE}\n$answer")
        h.vm.send(text)
        advanceUntilIdle()
    }

    private fun request(text: String, category: MemoryCategory) =
        MemorySaveRequest(text, category, MemoryProvenance.USER_EXPLICIT, MemoryItem.DEFAULT_IMPORTANCE)

    private fun memoryFiles(fs: FileSystem): List<String> {
        val dir = "$ROOT/agent/memory".toPath()
        if (!fs.exists(dir)) return emptyList()
        return fs.list(dir).map { it.name }.sorted()
    }

    private companion object {
        const val ROOT = "/models"

        /** Two live facts that both answer to "manager" but have different subjects. */
        const val A = "my manager is Ahmed"
        const val B = "the manager of the Cairo office is Sara"
        const val AR = "مديري هو أحمد"
    }
}
