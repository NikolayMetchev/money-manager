package com.moneymanager.ui.screens.why

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.ui.foundation.PaneScope

/** What can be done on the page of a transaction, and what is listed there before Why. */
class PageExtras(
    val actions: List<PageAction> = emptyList(),
    val details: LazyListScope.() -> Unit = {},
)

/** The part of the app that changes transactions adds itself to their page with this. */
interface TransactionExtras {
    @Composable
    fun PaneScope.extrasOf(transaction: Long): PageExtras
}
