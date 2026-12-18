package com.bonsai.chat.agent.schedule

import com.bonsai.chat.agent.AgentPreTurnHook
import com.bonsai.chat.agent.memory.MemoryCommandParser
import com.bonsai.chat.agent.memory.MemoryParseResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one user turn did to schedules. */
sealed interface ScheduleTurnOutcome {

    /** The turn was not a Schedule Command; it went on unchanged. */
    data object NotACommand : ScheduleTurnOutcome

    /**
     * A Memory Command claimed the turn first. Memory and schedules both open
     * with an imperative verb, so precedence is fixed rather than left to
     * registration order.
     */
    data object MemoryCommand : ScheduleTurnOutcome

    /** The gate was off, so nothing was stored and nothing was armed. */
    data object GateOff : ScheduleTurnOutcome

    data class Refused(
        val reason: ScheduleRefusalReason,
        val language: ScheduleLanguage,
        val message: String,
    ) : ScheduleTurnOutcome

    data class NotPersisted(val language: ScheduleLanguage) : ScheduleTurnOutcome

    data class NotArmed(
        val language: ScheduleLanguage,
        val schedule: Schedule,
        val message: String,
    ) : ScheduleTurnOutcome

    data class Created(
        val language: ScheduleLanguage,
        val schedule: Schedule,
        val sentence: String,
        val row: String,
        val card: String,
    ) : ScheduleTurnOutcome
}

/** The one user-facing sentence for an outcome, or null when there is nothing to say. */
fun ScheduleTurnOutcome.notice(): String? = when (this) {
    ScheduleTurnOutcome.NotACommand,
    ScheduleTurnOutcome.MemoryCommand,
    ScheduleTurnOutcome.GateOff,
    -> null
    is ScheduleTurnOutcome.Refused -> message
    is ScheduleTurnOutcome.NotPersisted -> SchedulePhrases.notPersisted(language)
    is ScheduleTurnOutcome.NotArmed -> message
    is ScheduleTurnOutcome.Created -> sentence
}

/**
 * The pre-turn hook that turns an explicit "remind me at 5pm to call mom" into
 * an armed Schedule, and turns everything else into nothing.
 *
 * It is registered on the gate, which is the only way it is reached: with the
 * assistant off the gate runs no hook at all, so this object is never invoked,
 * no pattern is matched, no file is written and no trigger is armed. The
 * service gates its own writes and arming as well, so there is no second path
 * into the store or into the platform scheduler.
 */
class ScheduleHook(
    private val service: ScheduleService,
    private val parser: ScheduleCommandParser = ScheduleCommandParser(),
    private val memoryClaims: (String) -> Boolean = { message ->
        MemoryCommandParser().parse(message) != MemoryParseResult.NotACommand
    },
    private val onNotice: (String) -> Unit = {},
) : AgentPreTurnHook {

    private val _lastOutcome = MutableStateFlow<ScheduleTurnOutcome?>(null)

    /** The outcome of the most recent turn, for the UI and for tests. */
    val lastOutcome: StateFlow<ScheduleTurnOutcome?> = _lastOutcome.asStateFlow()

    override suspend fun onUserTurn(userText: String) {
        val outcome = handle(userText)
        _lastOutcome.value = outcome
        outcome.notice()?.let(onNotice)
    }

    /** One turn, parsed and — only through the gate — stored and armed. */
    suspend fun handle(userText: String): ScheduleTurnOutcome {
        if (memoryClaims(userText)) return ScheduleTurnOutcome.MemoryCommand

        val parsed = when (val result = parser.parse(userText)) {
            is ScheduleParseResult.NotACommand -> return ScheduleTurnOutcome.NotACommand
            is ScheduleParseResult.Refused ->
                return ScheduleTurnOutcome.Refused(result.reason, result.language, result.message)
            is ScheduleParseResult.Reminder -> result
        }

        return when (val outcome = service.create(parsed.language, parsed.draft)) {
            is ScheduleCreateOutcome.GateOff -> ScheduleTurnOutcome.GateOff
            is ScheduleCreateOutcome.Refused ->
                ScheduleTurnOutcome.Refused(outcome.reason, outcome.language, outcome.message)
            is ScheduleCreateOutcome.NotPersisted ->
                ScheduleTurnOutcome.NotPersisted(outcome.language)
            is ScheduleCreateOutcome.NotArmed ->
                ScheduleTurnOutcome.NotArmed(outcome.language, outcome.schedule, outcome.message)
            is ScheduleCreateOutcome.Created -> ScheduleTurnOutcome.Created(
                language = outcome.language,
                schedule = outcome.schedule,
                sentence = outcome.sentence,
                row = outcome.row,
                card = outcome.card,
            )
        }
    }
}
