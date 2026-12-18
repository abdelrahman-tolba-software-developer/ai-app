package com.bonsai.chat.agent.testing

import com.bonsai.chat.agent.tools.FailureKind
import com.bonsai.chat.agent.tools.ToolContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The fake tool carries the call log every duplicate-suppression assertion depends on. */
class FakeToolTest {

    private val args = Json.parseToJsonElement("""{"query":"Ahmed"}""").jsonObject

    private fun context() = ToolContext(
        planId = "plan-1",
        stepId = "step-1",
        idempotencyKey = "key-1",
        clock = FakeMonotonicClock(),
        integrations = FakePlatformIntegrations(),
    )

    @Test
    fun executeReturnsTheScriptedResult() = runTest {
        val tool = FakeTool()
        val result = tool.execute(args, context())
        assertTrue(result.ok)
        assertEquals("scripted ok", result.summary)
    }

    @Test
    fun callLogRecordsTheArgumentsAndTheContext() = runTest {
        val tool = FakeTool()
        val ctx = context()

        tool.execute(args, ctx)

        val call = tool.calls.single()
        assertEquals(args, call.args)
        assertEquals(ctx.idempotencyKey, call.ctx.idempotencyKey)
        assertEquals(ctx.stepId, call.ctx.stepId)
    }

    @Test
    fun invocationCountIsAssertableWithoutADevice() = runTest {
        val tool = FakeTool()
        assertEquals(0, tool.callCount)

        tool.execute(args, context())

        assertEquals(1, tool.callCount)
    }

    @Test
    fun scriptedFailureIsReturnedAsAValue() = runTest {
        val tool = FakeTool()
        tool.result = FakeTool.failureResult(FailureKind.PERMISSION_DENIED)

        val result = tool.execute(args, context())

        assertFalse(result.ok)
        assertEquals(FailureKind.PERMISSION_DENIED, result.failure)
    }

    @Test
    fun scriptedThrowPropagates() = runTest {
        val tool = FakeTool()
        tool.scriptedThrow = IllegalStateException("the platform refused")

        assertFailsWith<IllegalStateException> { tool.execute(args, context()) }
        assertEquals(1, tool.callCount)
    }

    @Test
    fun crashAfterDispatchLogsTheCallAndNeverSettles() = runTest {
        val tool = FakeTool()
        tool.crashAfterDispatch = true

        assertFailsWith<SimulatedProcessDeath> { tool.execute(args, context()) }

        assertEquals(1, tool.callCount, "the dispatch happened; only the settle is missing")
    }

    @Test
    fun neverSettleDispatchesWithoutReturning() = runTest {
        val tool = FakeTool()
        tool.neverSettle = true

        val job = launch { tool.execute(args, context()) }
        runCurrent()

        assertEquals(1, tool.callCount)
        assertTrue(job.isActive, "a tool that never settles must not return")
        job.cancel()
    }
}
