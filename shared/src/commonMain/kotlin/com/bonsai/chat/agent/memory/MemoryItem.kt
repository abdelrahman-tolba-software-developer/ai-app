package com.bonsai.chat.agent.memory

import kotlinx.serialization.Serializable

/**
 * What a Memory Item is about. Inferred from bilingual keyword tables by
 * [MemoryCategories], never by the model.
 */
@Serializable
enum class MemoryCategory { LOCATIONS, CONTACTS, USER_PROFILE, TASKS, CONTEXT }

/**
 * Where a Memory Item came from. Because the only writer is an explicit user
 * instruction there is no model-assigned confidence: an item is either stated
 * or a correction of something stated earlier.
 */
@Serializable
enum class MemoryProvenance { USER_EXPLICIT, USER_CORRECTION }

/**
 * One stored fact about the user.
 *
 * [categories] keeps every category the fact earned: an exact normalised
 * duplicate merges its category into the existing item instead of adding a
 * second one, and [category] is simply the first entry.
 *
 * [deletedAtMs], [supersededById] and [supersedesId] are part of the on-disk
 * shape so later memory tickets do not need a migration; nothing in this
 * ticket sets them.
 */
@Serializable
data class MemoryItem(
    val id: String,
    val text: String,
    val categories: List<MemoryCategory> = listOf(MemoryCategory.CONTEXT),
    val provenance: MemoryProvenance = MemoryProvenance.USER_EXPLICIT,
    val importance: Int = DEFAULT_IMPORTANCE,
    val createdAtMs: Long = 0,
    val lastConfirmedAtMs: Long = 0,
    val deletedAtMs: Long? = null,
    val supersededById: String? = null,
    val supersedesId: String? = null,
) {
    /** The primary category; [MemoryCategory.CONTEXT] when the list is empty. */
    val category: MemoryCategory get() = categories.firstOrNull() ?: MemoryCategory.CONTEXT

    companion object {
        const val MIN_IMPORTANCE = 1
        const val MAX_IMPORTANCE = 5
        const val DEFAULT_IMPORTANCE = 3
    }
}
