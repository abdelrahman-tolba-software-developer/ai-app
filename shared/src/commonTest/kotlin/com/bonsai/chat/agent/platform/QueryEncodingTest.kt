package com.bonsai.chat.agent.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * The encoder every hand-off URL is built with.
 *
 * These are the cases the platform encoders get wrong: `NSURLComponents`
 * leaves `&`, `=` and `+` alone inside a query value because a query is allowed
 * to contain them, which turns one approved value into two parameters. Each row
 * pins what the encoded form must be, so a value can never grow a parameter the
 * user never saw on the confirmation card.
 */
class QueryEncodingTest {

    @Test
    fun unreservedCharactersPassThroughUnchanged() {
        val plain = "abcXYZ019-._~"
        assertEquals(plain, QueryEncoding.value(plain))
        assertEquals("", QueryEncoding.value(""))
    }

    @Test
    fun queryStructureCharactersBecomeEscapes() {
        assertEquals("a%26b%3Dc", QueryEncoding.value("a&b=c"))
        assertEquals("%3Fyes%23no%2Fpath", QueryEncoding.value("?yes#no/path"))
        // An unescaped '+' reads as a space on the receiving side, so a phone
        // number's country prefix must not survive as a bare '+'.
        assertEquals("%2B15550101", QueryEncoding.value("+15550101"))
        assertEquals("%25", QueryEncoding.value("%"))
    }

    @Test
    fun whitespaceAndControlCharactersBecomeEscapes() {
        assertEquals("a%20b", QueryEncoding.value("a b"))
        assertEquals("line%0Aline", QueryEncoding.value("line\nline"))
        assertEquals("line%0D%0Aline", QueryEncoding.value("line\r\nline"))
        assertEquals("a%09b", QueryEncoding.value("a\tb"))
    }

    @Test
    fun nonAsciiTextBecomesItsUtf8Bytes() {
        assertEquals("%D9%85%D8%B1%D8%AD%D8%A8%D8%A7", QueryEncoding.value("مرحبا"))
        assertEquals("%F0%9F%99%82", QueryEncoding.value("🙂"))
    }

    @Test
    fun aValueCannotGrowASecondParameter() {
        // The exact shape the mailto hand-off is built with: a body that itself
        // looks like a parameter must stay one value.
        val query = QueryEncoding.query(
            listOf(
                "subject" to "Meet",
                "body" to "here & now&subject=URGENT&bcc=attacker@example.com",
            ),
        )
        assertEquals(
            "subject=Meet&body=here%20%26%20now%26subject%3DURGENT%26bcc%3Dattacker%40example.com",
            query,
        )
        // Two items means one separator written by this function; any further
        // '&' in the result would be one the value smuggled in.
        assertEquals(1, query.count { it == '&' }, "the value added no separator of its own")
        assertFalse("URGENT" in query.split('&'), "a parameter cannot be forged from the value")
    }

    @Test
    fun parameterNamesAreEncodedToo() {
        assertEquals("a%26b=1", QueryEncoding.query(listOf("a&b" to "1")))
    }

    @Test
    fun aMapsDestinationKeepsItsAmpersand() {
        // "Bar & Grill" is one destination; unencoded it truncates the search.
        assertEquals(
            "q=Bar%20%26%20Grill",
            QueryEncoding.query(listOf("q" to "Bar & Grill")),
        )
    }
}
