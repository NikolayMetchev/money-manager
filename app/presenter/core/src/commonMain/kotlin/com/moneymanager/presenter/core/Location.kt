package com.moneymanager.presenter.core

/**
 * One thing with a page of its own, such as an account or a transaction. Refs that are equal are the same page, and
 * [toString] tells it from every other, so a data class fits.
 */
interface PageRef

/**
 * Where a person is: a place, and the pages opened in it one after the other. The place's own list comes first, and each
 * page of [path] was opened from the one before it.
 */
data class Location(
    val place: Place,
    val path: List<PageRef> = emptyList(),
) {
    /** [ref] opened from the page [depth] steps into the path (0 is the list): what was open beyond it is closed. */
    fun opened(
        depth: Int,
        ref: PageRef,
    ): Location = copy(path = path.take(depth) + ref)

    /** As it was before the page [depth] steps into the path was opened. */
    fun closed(depth: Int): Location = copy(path = path.take(depth - 1))
}
