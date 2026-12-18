package com.bonsai.chat.agent.grants

import kotlinx.serialization.Serializable

/**
 * How far one authorisation reaches.
 *
 * [ONCE] covers exactly this step of this plan and is consumed when the step
 * settles. [STANDING] covers the tool — optionally scoped — until it expires or
 * is revoked. There is deliberately no third mode: an authorisation is either
 * for the action in front of the user or for the tool going forward, and
 * "permanent" is not a thing the assistant can hold (ADR 0005).
 */
@Serializable
enum class GrantMode { ONCE, STANDING }

/**
 * Where a Grant came from. Every value is a user surface.
 *
 * The set is closed on purpose: there is no `MODEL`, no `PLAN` and no
 * `SCHEDULE` member, so "the model granted itself" is not representable. A
 * Grant is created only by an explicit user action, and this enum is what makes
 * that a type fact rather than a comment (ADR 0005).
 */
@Serializable
enum class GrantSource {
    /** The user tapped Approve on the confirmation card during a turn. */
    USER_TURN,

    /** The user created or renewed it on the permissions screen. */
    USER_SETTINGS,

    /** The user tapped an Approve action on a notification. */
    NOTIFICATION_ACTION,
}

/**
 * The kind of thing a scope narrows a Grant to.
 *
 * The spec names these kinds; how a [DESTINATION] string is normalised and
 * matched against a resolved argument is explicitly left open by ADR 0005, so
 * this ticket stores the kind and value and matches a scope only by exact
 * equality. A null scope on a Grant means "any argument".
 */
@Serializable
enum class GrantScopeKind { CONTACT, CALENDAR, DESTINATION }

/** One concrete narrowing of a Grant: a contact, a calendar, or a destination. */
@Serializable
data class GrantScope(
    val kind: GrantScopeKind,
    val value: String,
)

/**
 * One authorisation the assistant holds to invoke a tool.
 *
 * Distinct from — and never substituted by — an operating-system permission: a
 * standing Grant does not create a calendar permission, and a granted calendar
 * permission does not waive a confirmation. Both are required where a tool needs
 * both, and neither stands in for the other (ADR 0005).
 *
 * The lifecycle is three independent timestamps rather than one status:
 *  - [revokedAtMs] — the user withdrew it; takes effect immediately;
 *  - [consumedAtMs] — a [GrantMode.ONCE] Grant spent when its step settled;
 *  - [expiresAtMs] — a [GrantMode.STANDING] Grant's own end, never extended
 *    silently, renewal being a fresh explicit action.
 *
 * A Grant is active only while none of the three has happened. [isActive] is the
 * single predicate every read path consults, so "is this still held?" is one
 * question with one answer rather than a check scattered across callers.
 */
@Serializable
data class Grant(
    val id: String,
    /** The namespaced tool name this authorises, e.g. `phone.dial`. */
    val toolName: String,
    /** Null means "any argument" — the Grant covers the whole tool. */
    val scope: GrantScope? = null,
    val mode: GrantMode,
    val source: GrantSource,
    val createdAtMs: Long,
    /**
     * The instant a [GrantMode.STANDING] Grant lapses on its own. Null for a
     * [GrantMode.ONCE] Grant, which is bounded by its step rather than by time:
     * it is consumed at settle and never covers a later invocation, because
     * coverage only ever consults standing grants.
     */
    val expiresAtMs: Long? = null,
    /** Set the moment the user revokes; revocation takes effect immediately. */
    val revokedAtMs: Long? = null,
    /** Set when a [GrantMode.ONCE] Grant's step settles; the Grant is spent. */
    val consumedAtMs: Long? = null,
) {
    val isRevoked: Boolean get() = revokedAtMs != null

    val isConsumed: Boolean get() = consumedAtMs != null

    fun isExpired(nowMs: Long): Boolean = expiresAtMs != null && nowMs >= expiresAtMs

    /** True only while unrevoked, unconsumed and unexpired. */
    fun isActive(nowMs: Long): Boolean = !isRevoked && !isConsumed && !isExpired(nowMs)

    /** True when this is a standing Grant still covering its tool right now. */
    fun isLiveStanding(nowMs: Long): Boolean = mode == GrantMode.STANDING && isActive(nowMs)

    companion object {
        /** A standing Grant lapses here unless the user renews it explicitly. */
        const val STANDING_DEFAULT_TTL_MS: Long = 30L * 24 * 60 * 60 * 1000

        /** The hard ceiling: no standing Grant may be created to outlive this. */
        const val STANDING_MAX_TTL_MS: Long = 90L * 24 * 60 * 60 * 1000
    }
}
