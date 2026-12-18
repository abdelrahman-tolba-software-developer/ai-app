package com.bonsai.chat.agent.testing

import com.bonsai.chat.engine.ChatRole
import com.bonsai.chat.engine.EngineMessage
import com.bonsai.chat.engine.GenEvent
import com.bonsai.chat.engine.ModelConfig
import com.bonsai.chat.engine.TurnParams
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The fake engine is the seam every later agent test speaks through, so it is tested itself. */
class FakeLlmEngineTest {

    private fun params(assistantPrefix: String = "") = TurnParams(
        temperature = 0f,
        topP = 1f,
        topK = 1,
        minP = 0f,
        presencePenalty = 0f,
        repeatPenalty = 1f,
        repeatLastN = 64,
        maxTokens = 384,
        stopTags = listOf(FakeLlmEngine.CLOSER),
        assistantPrefix = assistantPrefix,
    )

    private fun history() = listOf(
        EngineMessage(ChatRole.SYSTEM, "You are Bonsai."),
        EngineMessage(ChatRole.USER, "call Ahmed"),
    )

    private suspend fun loaded(): FakeLlmEngine =
        FakeLlmEngine().apply { loadModel("/models/fake.gguf", ModelConfig()) }

    private fun textOf(events: List<GenEvent>): String =
        events.filterIsInstance<GenEvent.Chunk>().joinToString("") { it.text }

    @Test
    fun scriptedEventsReplayExactlyInOrder() = runTest {
        val engine = loaded()
        val scripted = listOf(GenEvent.Chunk("a"), GenEvent.Chunk("b"), GenEvent.Done)
        engine.script(*scripted.toTypedArray())
        assertEquals(scripted, engine.streamTurn(history(), params()).toList())
    }

    @Test
    fun everyPromptIsRecordedWithItsParameters() = runTest {
        val engine = loaded()
        engine.scriptText("one")
        engine.scriptText("two")

        engine.streamTurn(history(), params()).toList()
        engine.streamTurn(history(), params(assistantPrefix = "${FakeLlmEngine.OPENER}\n")).toList()

        assertEquals(2, engine.turns.size)
        assertEquals("You are Bonsai.", engine.turns[0].systemPrompt)
        assertTrue(engine.turns[0].prompt.contains("user: call Ahmed"))
        assertEquals("", engine.turns[0].params.assistantPrefix)
        assertEquals("${FakeLlmEngine.OPENER}\n", engine.turns[1].params.assistantPrefix)
    }

    @Test
    fun wellFormedToolCallIsReplayedVerbatim() = runTest {
        val engine = loaded()
        engine.scriptToolCall("contacts.lookup", """{"query":"Ahmed"}""")

        val raw = textOf(engine.streamTurn(history(), params()).toList())

        assertEquals(
            FakeLlmEngine.toolCallText("contacts.lookup", """{"query":"Ahmed"}"""),
            raw,
        )
        assertTrue(raw.startsWith(FakeLlmEngine.OPENER))
        assertTrue(raw.endsWith(FakeLlmEngine.CLOSER))
    }

    @Test
    fun malformedToolCallIsReplayedAndIsGenuinelyUnparseable() = runTest {
        val engine = loaded()
        engine.scriptMalformedToolCall()

        val raw = textOf(engine.streamTurn(history(), params()).toList())

        assertTrue(raw.contains(FakeLlmEngine.MALFORMED_PAYLOAD))
        assertFailsWith<SerializationException> {
            Json.parseToJsonElement(FakeLlmEngine.MALFORMED_PAYLOAD)
        }
    }

    @Test
    fun cancelMidStreamStopsTheTurnWithoutATerminalEvent() = runTest {
        val engine = loaded()
        engine.scriptHang(GenEvent.Chunk("a"), GenEvent.Chunk("b"), hangAfter = 0)
        val seen = mutableListOf<GenEvent>()

        val job = launch { engine.streamTurn(history(), params()).collect { seen += it } }
        runCurrent()
        assertEquals(listOf<GenEvent>(GenEvent.Chunk("a")), seen, "the turn hangs after the first chunk")

        engine.cancel()
        runCurrent()

        assertTrue(job.isCompleted, "cancel must end the in-flight turn")
        assertEquals(listOf<GenEvent>(GenEvent.Chunk("a")), seen, "nothing is emitted after a cancel")
        assertEquals(1, engine.cancels)
    }

    @Test
    fun unloadedEngineReportsAnErrorInsteadOfStreaming() = runTest {
        val engine = FakeLlmEngine()
        engine.scriptText("never replayed")

        assertEquals(
            listOf(GenEvent.Error(FakeLlmEngine.NO_MODEL_LOADED)),
            engine.streamTurn(history(), params()).toList(),
        )
        assertEquals(1, engine.turns.size, "the prompt is still recorded")
    }

    @Test
    fun anUnscriptedTurnFailsLoudly() = runTest {
        val engine = loaded()
        assertFailsWith<IllegalStateException> {
            engine.streamTurn(history(), params()).toList()
        }
    }

    @Test
    fun loadModelRecordsThePathAndConfig() = runTest {
        val engine = FakeLlmEngine()
        assertFalse(engine.isLoaded)

        engine.loadModel("/models/fake.gguf", ModelConfig(contextTokens = 4096))

        assertTrue(engine.isLoaded)
        assertEquals(listOf("/models/fake.gguf"), engine.loadedPaths)
        assertEquals(4096, engine.loadConfigs.single().contextTokens)
    }

    @Test
    fun unloadClearsTheLoadedFlag() = runTest {
        val engine = loaded()
        engine.unload()
        assertFalse(engine.isLoaded)
        assertEquals(1, engine.unloads)
    }
}
