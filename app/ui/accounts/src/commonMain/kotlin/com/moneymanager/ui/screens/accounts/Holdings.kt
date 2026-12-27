package com.moneymanager.ui.screens.accounts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.accounts.Holding
import com.moneymanager.presenter.accounts.Holdings
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.ListRow

/** The assets of an account that has many, and of one that it once held. Choosing one narrows the page to it. */
internal fun LazyListScope.holdingsPart(
    holdings: Holdings,
    onAsset: (String) -> Unit,
) {
    if (holdings.isEmpty) return
    item("holdings") {
        var more by rememberSaveable { mutableStateOf(false) }
        var gone by rememberSaveable { mutableStateOf(false) }

        @Composable
        fun row(holding: Holding) {
            ListRow(
                holding.asset.symbol,
                standing = holding.standing,
                amounts = listOf(holding.amount),
                onClick = { onAsset(holding.asset.symbol) },
            )
        }
        Column(Modifier.padding(bottom = 10.dp)) {
            holdings.listed.forEach { row(it) }
            if (holdings.more.isNotEmpty()) {
                Folded("${holdings.more.size} more that it holds", more, { more = it }, named = true) { holdings.more.forEach { row(it) } }
            }
            if (holdings.gone.isNotEmpty()) {
                Folded("${holdings.gone.size} that it no longer holds", gone, { gone = it }, named = true) {
                    holdings.gone.forEach { row(it) }
                }
            }
        }
    }
}
