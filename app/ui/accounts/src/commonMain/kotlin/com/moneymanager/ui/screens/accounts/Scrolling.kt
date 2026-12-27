package com.moneymanager.ui.screens.accounts

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.moneymanager.presenter.accounts.Payment
import com.moneymanager.presenter.accounts.Payments
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/** How many rows before the end the older ones are asked for. */
private const val NEAR_END = 20

/** Reads the older payments as the end of those listed is scrolled to. A search that stopped waits to be asked. */
@Composable
internal fun OlderAsScrolled(
    state: LazyListState,
    payments: Payments?,
    onOlder: () -> Unit,
) {
    if (payments == null || !payments.more || payments.lookedTo != null) return
    LaunchedEffect(state, payments.lines.size) {
        snapshotFlow {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            // Nothing is near the end of a list that isn't scrolled: it shows the newest.
            state.firstVisibleItemIndex > 0 && last >= info.totalItemsCount - NEAR_END
        }.distinctUntilChanged()
            .first { it }
        onOlder()
    }
}

/**
 * Scrolls the row of the transaction [at] to the middle, once. The payments are the last of the list, so their place is
 * counted from its end.
 */
@Composable
internal fun ScrolledTo(
    state: LazyListState,
    payments: Payments?,
    at: Long?,
) {
    var done by rememberSaveable(at) { mutableStateOf(false) }
    if (at == null || done || payments == null) return
    LaunchedEffect(state, payments) {
        val index = payments.lines.indexOfFirst { it is Payment && it.transaction == at }
        if (index < 0) return@LaunchedEffect
        val after = payments.lines.size - index + if (payments.more) 1 else 0
        val total = snapshotFlow { state.layoutInfo.totalItemsCount }.first { it > payments.lines.size }
        state.scrollToItem(total - after, -state.layoutInfo.viewportSize.height / 2)
        done = true
    }
}
