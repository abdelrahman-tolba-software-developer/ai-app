package com.bonsai.chat.agent.tools

/**
 * The one rule for "is this a phone number rather than a word that was typed
 * where a number was expected".
 *
 * Three tools take a recipient — `phone.dial`, `sms.compose` and
 * `whatsapp.open_chat` — and all three hand the value to a system component that
 * interprets it. A rule per tool would drift: one would open a dialler showing
 * `Sara` while another refused the same string, and the catalogue promises the
 * model one meaning for "the resolved phone number".
 *
 * A contact's *name* is the case this exists to catch. It is not a number, and a
 * hand-off that quietly accepted it would settle as though it had worked — the
 * card said a person, the composer shows an address the user never approved.
 * Refusing with `MISSING_ARGUMENT` is what makes the turn ask for the number.
 */
object PhoneNumber {

    /** Characters a diallable string may contain that are not part of the number. */
    private const val SEPARATORS = " ()-."

    /**
     * The two dial modifiers a phone application acts on rather than dialing:
     * `,` waits for a second dial tone, `;` inserts a pause. They belong to a
     * number a user dictated from a PBX menu, so a rule that rejected them would
     * reject a real number.
     */
    private const val MODIFIERS = ",;"

    /** The E.164 bounds: a country code plus subscriber number, never a fragment. */
    private const val MIN_DIGITS = 3
    private const val MAX_DIGITS = 15

    /**
     * True when [raw] can be handed to a dialler, an SMS composer or a chat
     * deep link as an address: an optional single leading `+`, then 3..15 digits
     * with separators between them and dial modifiers in between.
     *
     * Anything else fails — a name, an email address, a lone `+`, two addresses
     * joined by anything, or a string carrying a URI delimiter that would stop
     * being part of the number once it reached a URL.
     */
    fun diallable(raw: String): Boolean {
        val compact = raw.filter { !it.isWhitespace() && it !in SEPARATORS }
        val body = if (compact.startsWith("+")) compact.drop(1) else compact
        if (body.isEmpty()) return false
        // A second `+` is not a number and neither is anything that survives
        // trimming the separators out: `+1+2`, `555?duration=99`.
        if ('+' in body) return false
        // A modifier may not open or close the sequence: nothing would follow the
        // pause, and a leading one dials an empty number first.
        if (!body.first().isDigit() || !body.last().isDigit()) return false
        if (!body.all { it.isDigit() || it in MODIFIERS }) return false
        val digits = body.count { it.isDigit() }
        return digits in MIN_DIGITS..MAX_DIGITS
    }
}
