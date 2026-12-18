package com.bonsai.chat.agent

import com.bonsai.chat.models.BonsaiModelId

/**
 * Which models may enter the agent path at all.
 *
 * ADR 0001 requires this to be enforced in code where the agent path is
 * entered, not only documented: "the 2B may not plan at all; at most single
 * read-only calls behind a confirmation card". This slice dispatches a single
 * read-only call with **no** confirmation card — the ticket forbids building
 * one — so the 2B cannot enter this path at all. A 2B user keeps the plain chat
 * app they have today, and never reaches a tool.
 *
 * The 4B and the 9B were measured by the reliability spike and may enter. The
 * 27B is larger than the 9B and unmeasured; it is allowed rather than guessed
 * at, and the spike's own note stands — reliability on any model is a device
 * measurement, not a guarantee.
 */
object AgentModelGate {

    /** True when [id] may run an Agent Turn. */
    fun allows(id: BonsaiModelId): Boolean = id != BonsaiModelId.BONSAI_2B
}
