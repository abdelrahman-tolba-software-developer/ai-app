package com.bonsai.chat.agent.platform

/**
 * Percent-encoding for the query of a hand-off URL.
 *
 * A hand-off URL is built from text the model supplied and the user approved:
 * a place name, a prefilled message, an email subject and body. `NSURLComponents`
 * does encode a query value, but only the characters a query component is
 * *allowed* to contain, and `&`, `=` and `+` are allowed there — so a body of
 * `meet at 5&subject=URGENT` comes back as two query items and Mail fills the
 * subject from text that was meant to be the body. A place named `Bar & Grill`
 * loses everything after the ampersand. The platform's own encoder therefore
 * cannot be trusted with values this app did not write.
 *
 * This encoder keeps only the RFC 3986 unreserved set and escapes everything
 * else, UTF-8 byte by byte, so a value stays exactly one value. It is shared,
 * pure and common so the same rule holds on every platform that builds a URL by
 * hand, and so the rule itself is testable without a device.
 */
object QueryEncoding {

    /** `ALPHA / DIGIT / "-" / "." / "_" / "~"`: the bytes that need no escape. */
    private const val UNRESERVED =
        "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~"

    private const val HEX = "0123456789ABCDEF"

    /** [raw] as one query value: unreserved bytes pass through, the rest become `%XX`. */
    fun value(raw: String): String {
        if (raw.isEmpty()) return raw
        return buildString(raw.length + 8) {
            raw.encodeToByteArray().forEach { byte ->
                val ch = byte.toInt() and 0xFF
                val char = ch.toChar()
                if (ch < 0x80 && UNRESERVED.indexOf(char) >= 0) append(char) else {
                    append('%')
                    append(HEX[ch shr 4])
                    append(HEX[ch and 0x0F])
                }
            }
        }
    }

    /**
     * The `percentEncodedQuery` for [items]: each name and value encoded on its
     * own, joined with `&`. A value can therefore never introduce another item,
     * which is the whole point of building the query here rather than letting
     * `NSURLComponents.queryItems` encode it.
     */
    fun query(items: List<Pair<String, String>>): String =
        items.joinToString(separator = "&") { (key, text) -> "${value(key)}=${value(text)}" }
}
