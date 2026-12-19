package com.bonsai.chat.agent.contacts

import com.bonsai.chat.agent.memory.MemoryText
import com.bonsai.chat.agent.platform.ContactCandidate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * One choice in a parked contacts disambiguation.
 *
 * The record is deliberately **language-neutral**: an ordinal, a contact
 * identifier and the contact's own display name. Nothing about it says which
 * language the user was writing in, so a disambiguation parked in English can
 * be answered in Arabic and the other way round — the same construction the
 * memory layer uses for a parked forget decision.
 */
data class ContactPickOption(
    val ordinal: Int,
    val contactId: String,
    val displayName: String,
)

/**
 * A lookup that matched several people, parked until the user picks.
 *
 * Nothing has been chosen and nothing has been dialled when this exists: the
 * numbered list is the question. It lives for the session only — a process
 * death drops it, and dropping it destroys nothing because a lookup changed
 * nothing.
 */
data class ContactPickList(
    val query: String,
    val options: List<ContactPickOption>,
)

/** What the user said about a parked contacts pick. */
sealed interface ContactPickResult {

    /** Exactly one option was named, by ordinal or by exact name. */
    data class Chosen(val option: ContactPickOption) : ContactPickResult

    /** It looks like an answer, but it names nothing on the list (or several). */
    data object Unresolved : ContactPickResult

    /** It is not an answer to the parked question at all; the turn goes on. */
    data object NotAPick : ContactPickResult
}

/**
 * Resolves a reply to a parked contacts pick, deterministically.
 *
 * Three forms, in both languages at parity:
 *
 *  - a digit — `2`, `٢` — folded to ASCII before matching;
 *  - an ordinal word — `the second one`, `الثاني` — with or without the
 *    definite article;
 *  - an exact run of words that appears in exactly one option's display name.
 *
 * Matching stays literal: [MemoryText.fold] normalises Arabic spelling
 * variants and case, but it never transliterates, so an Arabic name does not
 * match a Latin spelling and the reply surfaces as no pick rather than as the
 * wrong person. An ordinal outside the list, or a name that appears in several
 * options, is [ContactPickResult.Unresolved] — the decision stays parked and
 * nothing is chosen on the user's behalf.
 */
object ContactPickParser {

    fun parse(message: String, options: List<ContactPickOption>): ContactPickResult {
        if (options.isEmpty()) return ContactPickResult.NotAPick
        val tokens = tokensOf(message)
        if (tokens.isEmpty() || tokens.size > MAX_TOKENS) return ContactPickResult.NotAPick

        val ordinals = tokens.mapNotNull { token -> ordinalOf(token) }
        if (ordinals.isNotEmpty()) {
            // An ordinal answer must be an ordinal and nothing else: a sentence
            // that merely contains "second" is a new instruction, not a pick.
            val stray = tokens.filter { token -> ordinalOf(token) == null && token !in FILLER }
            if (stray.isNotEmpty() || ordinals.size > 1) return ContactPickResult.NotAPick
            val chosen = options.firstOrNull { it.ordinal == ordinals.single() }
            return if (chosen == null) ContactPickResult.Unresolved else ContactPickResult.Chosen(chosen)
        }

        // A name pick has to be a real name, not a one-letter acknowledgement
        // that happens to appear inside a display name.
        if (tokens.size == 1 && tokens.single().length < MIN_SINGLE_TOKEN) return ContactPickResult.NotAPick

        val matches = options.filter { option -> containsRun(option.displayName, tokens) }
        return when (matches.size) {
            0 -> ContactPickResult.NotAPick
            1 -> ContactPickResult.Chosen(matches.single())
            else -> ContactPickResult.Unresolved
        }
    }

    /** Folded word tokens: lowercased, Arabic digits and alef variants normalised. */
    private fun tokensOf(text: String): List<String> =
        MemoryText.fold(text)
            .split(' ', '\n', '\t')
            .map { token -> token.trim { c -> !c.isLetterOrDigit() } }
            .filter { it.isNotEmpty() }

    /** The 1-based ordinal a token names, or null when it names none. */
    private fun ordinalOf(token: String): Int? {
        if (token.isNotEmpty() && token.all(Char::isDigit)) return token.toIntOrNull()
        return ORDINALS[token]
    }

    /** True when [tokens] appear as one contiguous run inside [name]. */
    private fun containsRun(name: String, tokens: List<String>): Boolean {
        val stored = tokensOf(name)
        if (tokens.size > stored.size) return false
        for (start in 0..(stored.size - tokens.size)) {
            if ((0 until tokens.size).all { offset -> stored[start + offset] == tokens[offset] }) return true
        }
        return false
    }

    private const val MAX_TOKENS = 6
    private const val MIN_SINGLE_TOKEN = 2

    // Declared before the maps that read them: object initialisers run in
    // declaration order, so a map built from a list declared later would read
    // an uninitialised field.
    private val ENGLISH_ORDINALS = listOf(
        "first", "second", "third", "fourth", "fifth",
        "sixth", "seventh", "eighth", "ninth", "tenth",
    )

    private val ARABIC_ORDINALS = listOf(
        "الأول", "الثاني", "الثالث", "الرابع", "الخامس",
        "السادس", "السابع", "الثامن", "التاسع", "العاشر",
    )

    private val ORDINALS: Map<String, Int> = buildMap {
        ENGLISH_ORDINALS.forEachIndexed { index, word ->
            put(MemoryText.fold(word), index + 1)
            put(MemoryText.fold("${index + 1}${suffixOf(index + 1)}"), index + 1)
        }
        ARABIC_ORDINALS.forEachIndexed { index, word ->
            val folded = MemoryText.fold(word)
            put(folded, index + 1)
            put(folded.removePrefix("ال"), index + 1)
        }
    }

    private fun suffixOf(ordinal: Int): String = when {
        ordinal % 100 in 11..13 -> "th"
        ordinal % 10 == 1 -> "st"
        ordinal % 10 == 2 -> "nd"
        ordinal % 10 == 3 -> "rd"
        else -> "th"
    }

    /** Words allowed beside an ordinal, in both languages. */
    private val FILLER: Set<String> = (
        listOf(
            "the", "one", "ones", "number", "option", "item", "choice", "pick",
            "of", "them", "please", "just", "only", "that", "this", "it",
        ) + listOf(
            "ال", "رقم", "الخيار", "البند", "من", "قائمه", "قائمة", "لو", "سمحت",
            "فضلك", "اختر", "اختار", "هذا", "هذه", "ذلك", "الذي", "التي", "فقط",
        )
        ).map(MemoryText::fold).toSet()
}

/**
 * The payload shape the contacts tool writes and the turn layer reads back.
 *
 * Keeping the codec beside the records means the tool, the phrase layer and
 * the parked pick all agree on one shape: `query` on every result, `resolved`
 * on a single match, `candidates` on an ambiguous one. A payload that does not
 * decode is null, never an exception — the caller then falls back to the
 * generic honest sentence rather than guessing at a contacts-shaped one.
 */
object ContactPickCodec {

    /** The payload for a lookup that resolved to exactly one person. */
    fun resolvedPayload(query: String, contact: ContactCandidate): JsonObject = buildJsonObject {
        put(KEY_QUERY, query)
        put(KEY_RESOLVED, buildJsonObject {
            put(KEY_ID, contact.id)
            put(KEY_NAME, contact.displayName)
            put(
                KEY_PHONES,
                buildJsonArray { contact.phoneNumbers.forEach { add(JsonPrimitive(it)) } },
            )
            put("emails", buildJsonArray { contact.emailAddresses.forEach { add(JsonPrimitive(it)) } })
            if (contact.postalAddress != null) {
                put(KEY_ADDRESS, contact.postalAddress)
            } else {
                put(KEY_ADDRESS, JsonNull)
            }
        })
    }

    /** The payload for a lookup that matched several people: the numbered list. */
    fun pickPayload(query: String, candidates: List<ContactCandidate>): JsonObject = buildJsonObject {
        put(KEY_QUERY, query)
        put(
            KEY_CANDIDATES,
            buildJsonArray {
                optionsOf(candidates).forEach { option ->
                    add(
                        buildJsonObject {
                            put(KEY_ORDINAL, option.ordinal)
                            put(KEY_ID, option.contactId)
                            put(KEY_NAME, option.displayName)
                        },
                    )
                }
            },
        )
    }

    /** The payload for an honest failure that still names what was searched for. */
    fun failurePayload(query: String): JsonObject = buildJsonObject { put(KEY_QUERY, query) }

    /** The numbered, language-neutral options for [candidates], 1-based. */
    fun optionsOf(candidates: List<ContactCandidate>): List<ContactPickOption> =
        candidates.mapIndexed { index, candidate ->
            ContactPickOption(index + 1, candidate.id, candidate.displayName)
        }

    /** The single resolved contact a successful lookup carried, or null. */
    fun resolvedFrom(payload: JsonObject): ContactCandidate? = runCatching {
        val resolved = payload[KEY_RESOLVED]?.jsonObject ?: return@runCatching null
        ContactCandidate(
            id = resolved[KEY_ID]?.jsonPrimitive?.contentOrNull.orEmpty(),
            displayName = resolved[KEY_NAME]?.jsonPrimitive?.contentOrNull.orEmpty(),
            phoneNumbers = (resolved[KEY_PHONES] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty(),
            postalAddress = resolved[KEY_ADDRESS]?.jsonPrimitive?.contentOrNull,
            emailAddresses = (resolved["emails"] as? JsonArray)?.mapNotNull {
                (it as? JsonPrimitive)?.contentOrNull
            }.orEmpty(),
        ).takeIf { it.id.isNotEmpty() && it.displayName.isNotEmpty() }
    }.getOrNull()

    /** The parked numbered list an ambiguous lookup carried, or null. */
    fun pickListFrom(payload: JsonObject): ContactPickList? = runCatching {
        val query = payload[KEY_QUERY]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
        val candidates = payload[KEY_CANDIDATES]?.jsonArray ?: return@runCatching null
        val options = candidates.mapNotNull { element ->
            val option = element.jsonObject
            val ordinal = option[KEY_ORDINAL]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val id = option[KEY_ID]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = option[KEY_NAME]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            ContactPickOption(ordinal, id, name)
        }
        if (options.isEmpty()) null else ContactPickList(query, options)
    }.getOrNull()

    /** The name that was searched for, on any contacts payload. */
    fun queryFrom(payload: JsonObject): String? = runCatching {
        payload[KEY_QUERY]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    const val KEY_QUERY = "query"
    const val KEY_RESOLVED = "resolved"
    const val KEY_CANDIDATES = "candidates"
    private const val KEY_ORDINAL = "ordinal"
    private const val KEY_ID = "id"
    private const val KEY_NAME = "name"
    private const val KEY_PHONES = "phone_numbers"
    private const val KEY_ADDRESS = "postal_address"
}
