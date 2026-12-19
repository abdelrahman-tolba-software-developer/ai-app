package com.bonsai.chat.agent.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The hand-off URL builders, guarded at the source because nothing else can reach
 * them from here.
 *
 * Every hand-off is built out of text the model wrote and the user only ever saw
 * on a confirmation card, so an unescaped value is not a cosmetic bug: a body
 * containing `&body=` or `&bcc=` becomes a parameter the user never approved, and
 * an unescaped `+` reads back as a space. Both platforms do have exactly one
 * encoding step each — `Uri.encode` on Android, [com.bonsai.chat.agent.platform.QueryEncoding]
 * on iOS — and `QueryEncoding` itself is tested for what it escapes.
 *
 * What was never covered is the *pairing*: that a hand-off actually goes through
 * the encoder, and keeps going through it after the next tool is added. The
 * Android side is checkable as behaviour only with a device, and the iOS side is
 * invisible to these tests entirely — `iosMain` is not on the JVM test classpath,
 * so a hand-built query URL there would ship untested. Hence the same construction
 * the other configuration guards use: read the shipped sources and assert the
 * structure that keeps model text inside one value.
 *
 * This is a configuration check, not a behavioural one. It reads files, so it runs
 * on the JVM unit-test variant only.
 */
class HandOffUrlEncodingTest {

    // ---- Android: no value reaches a Uri unencoded -------------------------

    @Test
    fun everyAndroidUriValueIsEitherALiteralOrEncoded() {
        val args = arguments(source(ANDROID_ACTUAL), "Uri.parse(")
        assertTrue(
            args.isNotEmpty(),
            "$ANDROID_ACTUAL builds Uris, so this guard must have something to check",
        )
        args.forEach { arg ->
            // Everything concatenated into a Uri is either static text or an
            // encoded value. A bare `+ recipient` is how a scheme-specific part
            // gains a parameter nobody reviewed, so it is not allowed to appear.
            arg.split('+').drop(1).forEach { piece ->
                val part = piece.trim()
                assertTrue(
                    part.startsWith("\"") || part.startsWith("Uri.encode("),
                    "$ANDROID_ACTUAL builds a Uri from a raw value ($part); encode it or keep it inside a literal",
                )
            }
        }
    }

    @Test
    fun theAndroidHandOffsStillEncodeTheValuesThatCarryUserText() {
        val code = source(ANDROID_ACTUAL)
        listOf(
            "Uri.encode(recipient)",  // smsto: address
            "Uri.encode(to)",         // mailto: address
            "Uri.encode(subject)",    // mailto: subject header
            "Uri.encode(body)",       // mailto: body, the value full of '&' and '='
            "Uri.encode(prefilledText)", // wa.me text
            "Uri.encode(trimmed)",    // tel: number, geo: query, maps destination
        ).forEach { encoded ->
            assertTrue(
                code.contains(encoded),
                "$ANDROID_ACTUAL must still build its Uris with $encoded, or model text reaches another app as structure",
            )
        }
    }

    // ---- iOS: one encoder, and nothing that bypasses it ---------------------

    @Test
    fun everyIosQueryIsAssembledByTheOneEncoder() {
        val code = source(IOS_ACTUAL)
        val assigned = occurrences(code, "percentEncodedQuery =")
        assertTrue(
            assigned > 0,
            "$IOS_ACTUAL builds query URLs, so this guard must have something to check",
        )
        // Setting `query` instead of `percentEncodedQuery`, or concatenating a
        // query by hand, is the same defect as an unencoded Android Uri value.
        assertEquals(
            assigned,
            occurrences(code, "percentEncodedQuery = QueryEncoding.query("),
            "$IOS_ACTUAL must get every query from QueryEncoding, which is the encoder that escapes '&', '=' and '+'",
        )
    }

    @Test
    fun noIosUrlCarriesAQueryBuiltByHand() {
        val code = source(IOS_ACTUAL)
        quotedLiterals(code, "NSURL(string = \"").forEach { literal ->
            assertTrue(
                '?' !in literal,
                "$IOS_ACTUAL must not hand-build a query in \"$literal\"; assemble it with QueryEncoding",
            )
        }
        // NSURLComponents(string:) keeps the base's query only until the next
        // assignment: setting percentEncodedQuery replaces it outright. So a
        // parameter written into a base constant is not harmless, it is dropped,
        // and the hand-off silently loses the value it meant to send.
        listOf("MAPS_SEARCH_BASE", "WHATSAPP_SEND_BASE").forEach { name ->
            val base = quotedLiterals(code, "$name = \"").singleOrNull()
            assertTrue(base != null, "$IOS_ACTUAL must declare $name as a quoted constant")
            assertTrue(
                '?' !in base.orEmpty(),
                "$name must carry no query, because assigning percentEncodedQuery would discard it",
            )
        }
    }

    // ---- helpers ------------------------------------------------------------

    private fun source(relativePath: String): String {
        val file = File(repoRoot(), relativePath)
        assertTrue(file.isFile, "the source must exist at " + file.path)
        return file.readText()
    }

    /** How many times [token] appears in [text]. */
    private fun occurrences(text: String, token: String): Int {
        var count = 0
        var index = text.indexOf(token)
        while (index >= 0) {
            count++
            index = text.indexOf(token, index + token.length)
        }
        return count
    }

    /** The argument text of every [call] in [text], read across balanced parentheses. */
    private fun arguments(text: String, call: String): List<String> {
        val found = mutableListOf<String>()
        var index = text.indexOf(call)
        while (index >= 0) {
            var depth = 0
            var at = index + call.length - 1
            while (at < text.length) {
                when (text[at]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                if (depth == 0) break
                at++
            }
            found += text.substring(index + call.length, at)
            index = text.indexOf(call, at)
        }
        return found
    }

    /** The contents of the string literal that opens just after each [marker]. */
    private fun quotedLiterals(text: String, marker: String): List<String> {
        val found = mutableListOf<String>()
        var index = text.indexOf(marker)
        while (index >= 0) {
            val from = index + marker.length
            val end = text.indexOf('"', from)
            if (end < 0) break
            found += text.substring(from, end)
            index = text.indexOf(marker, end)
        }
        return found
    }

    /** The repository root, found by walking up from wherever the test task runs. */
    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        var depth = 0
        while (dir != null && depth < 8) {
            if (File(dir, "shared/src/iosMain/kotlin").isDirectory) return dir
            dir = dir.parentFile
            depth++
        }
        error("could not locate the repository root from " + File("").absolutePath)
    }

    private companion object {
        const val ANDROID_ACTUAL =
            "shared/src/androidMain/kotlin/com/bonsai/chat/agent/platform/PlatformIntegrations.android.kt"
        const val IOS_ACTUAL =
            "shared/src/iosMain/kotlin/com/bonsai/chat/agent/platform/PlatformIntegrations.ios.kt"
    }
}
