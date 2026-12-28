package com.moneymanager.remotestorage.sync

/** How the database here and its copy in the cloud stand, by their marks (design/database/history.md). */
enum class Standing {
    /** Nothing to do. */
    SAME,

    /** This device has changes that aren't in the cloud. */
    UPLOAD,

    /** The cloud has a newer copy, and nothing changed here. Nothing can be changed until it is downloaded. */
    DOWNLOAD,

    /** Both changed, or two devices uploaded at once: a person chooses. Nothing can be changed until then. */
    BOTH_CHANGED,
    ;

    val locksWrites: Boolean get() = this == DOWNLOAD || this == BOTH_CHANGED
}

/** [remembered] is the mark that this device last uploaded or downloaded, and [cloud] those of the current copies. */
internal fun standing(
    here: String,
    remembered: String?,
    cloud: List<String>,
): Standing {
    val there = cloud.singleOrNull()
    return when {
        cloud.isEmpty() -> Standing.UPLOAD
        there == null -> Standing.BOTH_CHANGED
        there == here -> Standing.SAME
        here == remembered -> Standing.DOWNLOAD
        there == remembered -> Standing.UPLOAD
        else -> Standing.BOTH_CHANGED
    }
}

/** A [Standing] and the current copies that it was worked out from. */
data class Comparison(
    val standing: Standing,
    val copies: List<CloudCopy>,
)
