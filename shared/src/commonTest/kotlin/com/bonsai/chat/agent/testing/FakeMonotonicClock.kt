package com.bonsai.chat.agent.testing

import com.bonsai.chat.agent.platform.MonotonicClock

/**
 * A monotonic clock that only moves when a test moves it, so expiry, backoff
 * and timeout behaviour are asserted without a real clock.
 */
class FakeMonotonicClock(private var now: Long = 0L) : MonotonicClock {

    override fun nowMs(): Long = now

    /** Move time forward. Never backwards: the contract is monotonic. */
    fun advance(byMs: Long) {
        require(byMs >= 0) { "a monotonic clock cannot go backwards" }
        now += byMs
    }
}
