package com.bonsai.chat.agent.receipts

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The idempotency key (ticket 17) asserted as a pure, stable function.
 *
 * The properties that make "never the same action twice, and a deliberate
 * rerun is a new action" true:
 *  - the same `planId|stepId|toolName|canonicalArgs` always hashes to the same
 *    SHA-256 hex key, so a retry reuses it;
 *  - argument key order and Unicode composition do not change the key (keys are
 *    sorted, every string is NFC-normalised);
 *  - a new step id — a second action the user asked for — gets a new key.
 */
class IdempotencyKeyTest {

    @Test
    fun theKeyIsAStableSha256HexOverTheCanonicalTuple() {
        val args = buildJsonObject { put("query", "coffee") }
        val first = idempotencyKey("plan-1", "s0", "maps.search", args)
        val again = idempotencyKey("plan-1", "s0", "maps.search", args)

        assertEquals(first, again, "the same tuple always hashes to the same key")
        assertEquals(64, first.length, "SHA-256 is 32 bytes, so 64 hex chars")
        assertTrue(
            first.all { it in '0'..'9' || it in 'a'..'f' },
            "the digest is lowercase hex: $first",
        )
    }

    @Test
    fun argumentKeyOrderDoesNotChangeTheKey() {
        val ab = buildJsonObject { put("a", "1"); put("b", "2") }
        val ba = buildJsonObject { put("b", "2"); put("a", "1") }

        assertEquals(
            idempotencyKey("p", "s", "t", ab),
            idempotencyKey("p", "s", "t", ba),
            "object keys are sorted before hashing, so their order is irrelevant",
        )
    }

    @Test
    fun canonicallyEquivalentArgumentsHashToTheSameKey() {
        // "café" precomposed (U+00E9) vs decomposed (e + U+0301 combining acute).
        val precomposed = buildJsonObject { put("q", "caf\u00e9") }
        val decomposed = buildJsonObject { put("q", "cafe\u0301") }

        assertEquals(
            idempotencyKey("p", "s", "t", precomposed),
            idempotencyKey("p", "s", "t", decomposed),
            "every string is NFC-normalised, so composed and decomposed match",
        )
    }

    @Test
    fun aDeliberateRerunIsANewStepWithANewKey() {
        val args = buildJsonObject { put("query", "coffee") }

        assertNotEquals(
            idempotencyKey("p", "s0", "maps.search", args),
            idempotencyKey("p", "s1", "maps.search", args),
            "a new step id — a second action the user asked for — gets a new key",
        )
    }

    @Test
    fun aDifferentToolOrPlanGetsADifferentKey() {
        val args = buildJsonObject { put("query", "coffee") }

        assertNotEquals(
            idempotencyKey("p", "s", "maps.search", args),
            idempotencyKey("p", "s", "message.send", args),
            "the tool name is part of the key",
        )
        assertNotEquals(
            idempotencyKey("p1", "s", "maps.search", args),
            idempotencyKey("p2", "s", "maps.search", args),
            "the plan id is part of the key",
        )
    }

    @Test
    fun canonicalArgsJsonIsCompactAndKeySorted() {
        val args = buildJsonObject { put("b", "2"); put("a", "1") }

        assertEquals(
            """{"a":"1","b":"2"}""",
            canonicalArgsJson(args),
            "sorted keys, no whitespace — the canonical form the key is hashed over",
        )
    }
}
