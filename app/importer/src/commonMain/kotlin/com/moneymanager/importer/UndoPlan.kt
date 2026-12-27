package com.moneymanager.importer

import com.moneymanager.importengineapi.ImportRequest

/** What undoing a change would do: the request, or why there is none. Either way, what it leaves as it is. */
sealed interface UndoPlan {
    /** What a later change replaced, or what has come to be needed, so that undoing doesn't touch it. */
    val left: List<LeftAlone>

    data class Possible(
        val request: ImportRequest,
        override val left: List<LeftAlone>,
    ) : UndoPlan

    data class Refused(
        val reason: UndoRefusal,
        override val left: List<LeftAlone> = emptyList(),
    ) : UndoPlan
}

/** Why a change can't be undone. */
enum class UndoRefusal {
    /** It read a file again, which replaced what was read before. */
    READ_AGAIN,

    /** A newer version of the app worked everything out again. */
    NEWER_VERSION,

    /** It erased a source, whose content is gone. */
    ERASED,

    /** Its sources have been erased since, so they can't be restored. */
    ERASED_SINCE,

    /** It deleted something that nothing used, which can be added again. */
    DELETED,

    /** What it added has been removed since. [UndoPlan.left] says by which change. */
    REMOVED_SINCE,

    /** Nothing is still as the change left it. */
    NOTHING_LEFT,
}

/** One thing of a change that undoing leaves as it is. `since` is the later change that it was last changed by. */
sealed interface LeftAlone {
    data class Source(
        val source: Long,
        val since: Long,
    ) : LeftAlone

    /** A decision that was taken back, replaced by another, or made again. */
    data class Decision(
        val decision: Long,
        val since: Long,
    ) : LeftAlone

    /** A name, identifier, owner or way through that was taken away and has been added again. */
    data class Fact(
        val entity: Long,
        val label: String,
        val value: String,
        val since: Long,
    ) : LeftAlone

    /** What an entity has one of, such as its location or a detail. */
    data class Setting(
        val entity: Long,
        val label: String,
        val since: Long,
    ) : LeftAlone

    data class Category(
        val category: Long,
        val since: Long,
    ) : LeftAlone

    /** A category that the change made, which payments or other categories have come to need. */
    data class CategoryInUse(
        val category: Long,
    ) : LeftAlone

    /** An account or person that the change made, which something has come to need. */
    data class EntityInUse(
        val entity: Long,
    ) : LeftAlone
}
