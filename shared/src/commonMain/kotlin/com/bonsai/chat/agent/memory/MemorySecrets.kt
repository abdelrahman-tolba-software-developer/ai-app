package com.bonsai.chat.agent.memory

/**
 * The secret shapes a save must refuse.
 *
 * A pasted credential must never become a durable fact about the user, so the
 * refusal is deterministic and conservative: it fires on the shape, not on a
 * judgement about whether the string really is a credential.
 */
internal object MemorySecrets {

    /** Known key prefixes; the length floor keeps "sk-1" from being refused. */
    private val keyPrefix = Regex(
        "(?:sk-|hf_|ghp_|gho_|xoxb-|xoxp-)[A-Za-z0-9_\\-]{6,}",
        RegexOption.IGNORE_CASE,
    )

    private val googleKey = Regex("AIza[0-9A-Za-z_\\-]{10,}")

    private val bearerHeader = Regex("bearer\\s+[A-Za-z0-9._\\-]{8,}", RegexOption.IGNORE_CASE)

    private val authorizationHeader = Regex("authorization\\s*:", RegexOption.IGNORE_CASE)

    /** A long run of letters and digits with no separators: the classic pasted token. */
    private val longAlphanumeric = Regex("[A-Za-z0-9]{24,}")

    /** A long run that also allows `_` and `-`, but only when it mixes letters and digits. */
    private val longMixed = Regex("[A-Za-z0-9_\\-]{40,}")

    fun looksLikeSecret(text: String): Boolean {
        if (keyPrefix.containsMatchIn(text)) return true
        if (googleKey.containsMatchIn(text)) return true
        if (bearerHeader.containsMatchIn(text)) return true
        if (authorizationHeader.containsMatchIn(text)) return true
        if (longAlphanumeric.containsMatchIn(text)) return true
        return longMixed.findAll(text).any { hasLetterAndDigit(it.value) }
    }

    private fun hasLetterAndDigit(run: String): Boolean =
        run.any(Char::isLetter) && run.any(Char::isDigit)
}
