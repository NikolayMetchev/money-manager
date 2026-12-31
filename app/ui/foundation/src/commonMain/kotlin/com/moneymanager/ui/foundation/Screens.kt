package com.moneymanager.ui.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.parts.PageAction

/** What one pane shows: the list of a place, or the page of one thing. */
typealias PaneContent = @Composable PaneScope.() -> Unit

/**
 * The lists and pages that a part of the app draws. The frame asks every one of them in turn, and says of a place or a
 * page that none of them draws that it isn't built.
 */
interface Screens {
    /** The list that [place] starts with. */
    fun list(place: Place): PaneContent? = null

    /** The page of one thing, whichever place it was reached from. */
    fun page(ref: PageRef): PaneContent? = null

    /** How many things wait in a place, for the number on its icon. */
    suspend fun counts(people: Set<Long>): Map<Place, Int> = emptyMap()

    /** Work awaiting review that can change without a ledger write. */
    @Composable
    fun pendingCount(place: Place): Int = 0

    /** What stands over whichever page is shown, such as a question about a save that goes on. */
    fun overlay(): (@Composable () -> Unit)? = null
}

/** What the frame gives a list or a page. */
class PaneScope internal constructor(
    /** Whose things to show: everyone's if it is empty. Search and links ignore it. */
    val people: Set<Long>,
    /** The page opened from this one, so that a list can mark it. */
    val chosen: PageRef?,
    /** Goes back. Null when there is nothing to go back to, or it is in sight beside this. */
    val back: PageAction?,
    private val revision: String,
    private val reads: PageReads,
    private val opens: (PageRef) -> Unit,
    private val replaces: (PageRef) -> Unit,
    private val replacesOpener: (PageRef) -> Unit,
    private val goes: (Place) -> Unit,
    private val narrows: (Set<Long>) -> Unit,
    private val closes: () -> Unit,
) {
    /** Shows the page of [ref] after this one, in place of whatever was opened from here. */
    fun open(ref: PageRef) = opens(ref)

    /** Shows the page of [ref] instead of this one, as the next question does after an answer. */
    fun replace(ref: PageRef) = replaces(ref)

    /** Shows the page of [ref] instead of this one and the one it was opened from, as when that one is part of another now. */
    fun replaceOpener(ref: PageRef) = replacesOpener(ref)

    fun goTo(place: Place) = goes(place)

    /** Shows only the things of [chosen], in every place that the filter by person applies to. */
    fun showOnly(chosen: Set<Long>) = narrows(chosen)

    /** Puts this page away, as after a form is sent or left: also when the page it was opened from is in sight beside it. */
    fun close() = closes()

    /**
     * Reads what a page shows: again when one of [keys] changes, and after every save, so that an open page stays
     * right. What was read before stays in sight meanwhile.
     */
    @Composable
    fun <T> read(
        vararg keys: Any?,
        load: suspend () -> T,
    ): State<PageRead<T>> = trackRead(readPage(revision, *keys, read = load))

    /**
     * Retains a ledger-backed result across navigation. An operation name identifies one loader and result type,
     * and [keys] must include all of its inputs other than the ledger revision.
     */
    @Composable
    fun <T> readCached(
        operation: String,
        vararg keys: Any?,
        load: suspend () -> T,
    ): State<PageRead<T>> = trackRead(loadPage(reads, listOf(operation, *keys), load))

    @Composable
    private fun <T> trackRead(result: State<PageRead<T>>): State<PageRead<T>> {
        val tour = LocalStartupTour.current
        if (tour != null) {
            val value = result.value
            LaunchedEffect(value) { if (value is PageRead.Ready) tour.read() }
        }
        return result
    }
}
