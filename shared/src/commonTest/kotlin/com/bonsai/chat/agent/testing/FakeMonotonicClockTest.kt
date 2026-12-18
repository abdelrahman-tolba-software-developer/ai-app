package com.bonsai.chat.agent.testing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Time in agent tests is injected, so the injected clock is tested itself. */
class FakeMonotonicClockTest {

    @Test
    fun timeOnlyMovesWhenTheTestMovesIt() {
        val clock = FakeMonotonicClock()
        assertEquals(0L, clock.nowMs())

        clock.advance(1_500L)
        assertEquals(1_500L, clock.nowMs())

        clock.advance(0L)
        assertEquals(1_500L, clock.nowMs())
    }

    @Test
    fun theClockRefusesToGoBackwards() {
        val clock = FakeMonotonicClock(10L)
        assertFailsWith<IllegalArgumentException> { clock.advance(-1L) }
        assertEquals(10L, clock.nowMs())
    }
}
