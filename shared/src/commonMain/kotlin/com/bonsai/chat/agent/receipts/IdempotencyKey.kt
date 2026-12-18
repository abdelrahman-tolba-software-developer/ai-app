package com.bonsai.chat.agent.receipts

import com.bonsai.chat.platform.Sha256
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Unicode NFC normalisation, so a canonically-equivalent argument — the same
 * text composed or decomposed — hashes to the same idempotency key. There is no
 * common-stdlib normaliser, so this is an expect/actual: the JVM uses
 * `java.text.Normalizer`, iOS uses Foundation's precomposed mapping. Purely a
 * canonicalisation step; it never changes what the tool is called with, only how
 * the key is computed.
 */
internal expect fun normalizeNfc(input: String): String

/**
 * A step's idempotency key: a stable SHA-256 over the canonical string
 * `planId|stepId|toolName|canonicalArgsJson` (spec § Idempotency).
 *
 * The key is stable across retries of the same step — a retry reuses it, so a
 * retry can never become a second action — while a deliberate "run it again"
 * creates a *new* step with a new step id and therefore a new key, because the
 * user is asking for a second action, not a retry.
 */
fun idempotencyKey(
    planId: String,
    stepId: String,
    toolName: String,
    args: JsonObject,
): String {
    val canonical = buildString {
        append(planId).append('|')
        append(stepId).append('|')
        append(toolName).append('|')
        append(canonicalArgsJson(args))
    }
    val bytes = canonical.encodeToByteArray()
    val sha = Sha256()
    sha.update(bytes, 0, bytes.size)
    return sha.digestHex()
}

/**
 * The canonical JSON of an argument object: object keys sorted, no whitespace,
 * and every string — key and value — normalised to Unicode NFC. Arrays keep
 * their order (position is meaning); numbers, booleans and null are emitted
 * verbatim. [JsonElement.toString] already produces compact, correctly-escaped
 * JSON, so the canonical form is deterministic for the same logical arguments.
 */
fun canonicalArgsJson(args: JsonObject): String = canonicalize(args).toString()

private fun canonicalize(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> JsonObject(
        element.entries
            .sortedBy { normalizeNfc(it.key) }
            .associate { (key, value) -> normalizeNfc(key) to canonicalize(value) },
    )
    is JsonArray -> JsonArray(element.map { canonicalize(it) })
    is JsonPrimitive ->
        if (element.isString) JsonPrimitive(normalizeNfc(element.content)) else element
    JsonNull -> JsonNull
}
