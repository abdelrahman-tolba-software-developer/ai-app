package com.bonsai.chat.agent.testing

import com.bonsai.chat.agent.platform.ArmResult
import com.bonsai.chat.agent.platform.PlatformScheduler
import com.bonsai.chat.agent.platform.TriggerRequest
import com.bonsai.chat.agent.schedule.TimingMode

/**
 * Hand-written [PlatformScheduler] that records every request and every
 * operation, so both "what the app asked for" and "what the platform actually
 * did" can be asserted in commonTest without a device.
 *
 * It models the one behaviour the disclosure depends on: a request never
 * decides the mode on its own. The platform reports [TimingMode.EXACT] only when
 * [exactTimingAlreadyGranted] says the user granted the exact-alarm permission
 * themselves, and otherwise reports exactly what was asked for.
 *
 * It also deliberately has no operation that could acquire a permission, for
 * the same reason the real seam has none.
 */
class FakePlatformScheduler(
    /** What the platform reports about the exact-alarm permission already being held. */
    var exactTimingAlreadyGranted: Boolean = false,
    /** When false, the platform refuses to arm anything at all. */
    var accepts: Boolean = true,
    /** When false, the platform cannot enumerate the triggers it holds. */
    var canEnumerate: Boolean = true,
) : PlatformScheduler {

    /** Every request handed to the platform, in order. */
    val requests = mutableListOf<TriggerRequest>()

    /** Every cancellation, in order. */
    val cancelled = mutableListOf<String>()

    /** Every operation name in call order, so a test can assert what was never called. */
    val operations = mutableListOf<String>()

    private val pending = linkedSetOf<String>()

    override suspend fun exactTimingAvailable(): Boolean {
        operations += "exactTimingAvailable"
        return exactTimingAlreadyGranted
    }

    override suspend fun arm(request: TriggerRequest): ArmResult? {
        operations += "arm"
        requests += request
        if (!accepts) return null
        pending += request.id
        val mode = if (exactTimingAlreadyGranted) TimingMode.EXACT else request.timing
        return ArmResult(id = request.id, atEpochMs = request.atEpochMs, timingMode = mode)
    }

    override suspend fun cancel(id: String): Boolean {
        operations += "cancel"
        cancelled += id
        return pending.remove(id)
    }

    override suspend fun armedIds(): Set<String> {
        operations += "armedIds"
        return if (canEnumerate) pending.toSet() else emptySet()
    }

    /** The triggers the platform currently holds. */
    fun pendingIds(): Set<String> = pending.toSet()

    /** Models a reboot or a package replace: the platform forgets everything it held. */
    fun forgetEverything() {
        pending.clear()
    }
}
