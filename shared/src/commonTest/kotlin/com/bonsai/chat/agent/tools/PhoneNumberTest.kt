package com.bonsai.chat.agent.tools

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The one number rule, asserted as a table.
 *
 * Three tools ask this question, and the interesting cases are the ones where a
 * plausible string is not a number: a contact's name (the value a model reaches
 * for when it skipped `contacts.lookup`), an email address, a fragment, or a
 * number carrying something that would change the meaning of the URI it lands in.
 * Dial modifiers — a wait for a second dial tone, a pause — are the opposite
 * case: they look unusual and are real numbers a user dictated from a phone menu.
 */
class PhoneNumberTest {

    @Test
    fun anOrdinaryNumberInAnyWrittenFormIsDiallable() {
        listOf(
            "+201001234567",
            "555-0101",
            "0044 20 7946 0958",
            "(555) 010 1234",
            "+1 (555) 010-1234",
            "5550101\t",
            "555.010.1234",
        ).forEach {
            assertTrue(PhoneNumber.diallable(it), "\"$it\" is a number")
        }
    }

    @Test
    fun aDialModifierStaysPartOfTheNumberWhenItSitsBetweenDigits() {
        listOf("+15550101,2020", "+15550101;2020", "5550101,4,7").forEach {
            assertTrue(PhoneNumber.diallable(it), "\"$it\" is a dial sequence")
        }
    }

    @Test
    fun aStringThatIsNotOneAddressIsRefused() {
        listOf(
            "Sara",
            "sara@example.com",
            "+",
            "12",
            "555;duration=99",
            "call me",
            "+1+2345",
            ",5550101",
            "5550101;",
            "+15550101?text=hi",
            "+15550101/+2222222",
            "555,0101,555,0101,555,0101",
            "",
            "   ",
        ).forEach {
            assertFalse(PhoneNumber.diallable(it), "\"$it\" is not a number")
        }
    }

    @Test
    fun theDigitBoundIsInclusiveAtBothEnds() {
        assertTrue(PhoneNumber.diallable("123"), "three digits is the floor")
        assertTrue(PhoneNumber.diallable("123456789012345"), "fifteen is the E.164 ceiling")
        assertFalse(PhoneNumber.diallable("1234567890123456"), "sixteen cannot be one number")
    }

    @Test
    fun onlyASingleLeadingPlusIsAccepted() {
        assertTrue(PhoneNumber.diallable("+15550101"))
        assertFalse(PhoneNumber.diallable("1+5550101"), "a plus mid-string is not a country code")
        assertFalse(PhoneNumber.diallable("++15550101"), "and two of them are not one either")
    }
}
