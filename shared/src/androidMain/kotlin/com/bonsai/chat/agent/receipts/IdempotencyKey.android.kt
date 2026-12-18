package com.bonsai.chat.agent.receipts

import java.text.Normalizer

/**
 * JVM NFC normalisation for the idempotency-key canonicalisation. Composed form,
 * so a decomposed argument hashes to the same key as its precomposed equivalent.
 */
internal actual fun normalizeNfc(input: String): String =
    Normalizer.normalize(input, Normalizer.Form.NFC)
