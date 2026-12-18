package com.bonsai.chat.agent.platform

/**
 * A monotonic time source, injected rather than read from the system, so every
 * agent test runs with no real clock: expiry, backoff and timeout behaviour are
 * asserted by moving this forward by hand.
 */
fun interface MonotonicClock {
    fun nowMs(): Long
}
