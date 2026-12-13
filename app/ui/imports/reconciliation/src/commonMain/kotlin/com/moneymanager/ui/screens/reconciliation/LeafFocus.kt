package com.moneymanager.ui.screens.reconciliation

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import com.moneymanager.domain.model.AccountId
import com.moneymanager.reconciliation.LegMatch
import com.moneymanager.reconciliation.ReconciliationResult
import com.moneymanager.reconciliation.UnmatchedSourceLeg

// Finding the row of one movement, so a link to it can open the list down to that row and scroll there.

/** Frames to wait for a row to appear in the list before giving up on scrolling to it. */
internal const val SCROLL_ATTEMPTS = 30

/** Test tag of the row a link named, which is marked in the list. */
internal const val HIGHLIGHTED_TAG = "reconciliation-highlighted"

/** Where a movement sits in the comparison: its [tab], the [prefix] of the list and the [wallet] and [month] groups holding it. */
internal data class LeafLocation(
    val tab: ResultTab,
    val prefix: String,
    val wallet: AccountId,
    val month: String,
)

/** Finds [transactionId] among [result]'s lists, grouped as the screen groups them; null when it is in none (or hidden). */
internal fun locateLeaf(
    result: ReconciliationResult,
    transactionId: Long,
    hideUnknownAssets: Boolean,
): LeafLocation? {
    fun LegMatch.holds() = sourceLegs.any { it.transactionId == transactionId }

    fun UnmatchedSourceLeg.holds() = leg.transactionId == transactionId
    return result.nearMatches.firstOrNull { it.holds() }?.let {
        LeafLocation(ResultTab.UNMATCHED, "near", it.sourceLeg.accountId, monthKey(it.sourceLeg.timestamp))
    } ?: result.missingInMm.firstOrNull { it.holds() && (!hideUnknownAssets || !it.assetUnknownToMm) }?.let {
        LeafLocation(ResultTab.UNMATCHED, "source-only", it.walletAccountId, monthKey(it.leg.timestamp))
    } ?: result.unlinkedLegs.firstOrNull { it.transactionId == transactionId }?.let {
        LeafLocation(ResultTab.UNMATCHED, "unlinked-source", it.accountId, monthKey(it.timestamp))
    } ?: result.matched.firstOrNull { it.holds() }?.let {
        val prefix = if (it.matchId == null) "not-accepted" else "accepted"
        LeafLocation(ResultTab.MATCHED, prefix, it.sourceLeg.accountId, monthKey(it.sourceLeg.timestamp))
    } ?: result.ignored.firstOrNull { it.holds() }?.let {
        LeafLocation(ResultTab.MATCHED, "ignored", it.walletAccountId, monthKey(it.leg.timestamp))
    }
}

/** The key of a row of a list: the transactions it shows, then where it sits, so it is unique and can be searched for. */
internal fun leafKey(
    transactionIds: List<Long>,
    month: String,
    index: Int,
): String = "leaf:${transactionIds.joinToString("+")}:$month:$index"

internal fun leafHolds(
    key: Any,
    transactionId: Long,
): Boolean {
    val ids =
        (key as? String)
            ?.takeIf { it.startsWith("leaf:") }
            ?.split(':')
            ?.getOrNull(1)
            ?.split('+')
    return ids?.contains(transactionId.toString()) == true
}

/** Passes every item through to [delegate] and notes the index of each keyed one, so a row can be scrolled to by its key. */
internal class IndexingScope(
    private val delegate: LazyListScope,
    private val indexByKey: MutableMap<Any, Int>,
) : LazyListScope by delegate {
    private var next = 0

    init {
        indexByKey.clear()
    }

    override fun item(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.() -> Unit,
    ) {
        key?.let { indexByKey[it] = next }
        next++
        delegate.item(key, contentType, content)
    }

    override fun items(
        count: Int,
        key: ((Int) -> Any)?,
        contentType: (Int) -> Any?,
        itemContent: @Composable LazyItemScope.(Int) -> Unit,
    ) {
        if (key != null) repeat(count) { indexByKey[key(it)] = next + it }
        next += count
        delegate.items(count, key, contentType, itemContent)
    }
}
