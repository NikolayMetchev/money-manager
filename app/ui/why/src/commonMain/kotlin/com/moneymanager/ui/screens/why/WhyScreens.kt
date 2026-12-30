package com.moneymanager.ui.screens.why

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.why.FactPlaceRef
import com.moneymanager.presenter.why.FileRowRef
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens

/** The page of a transaction with its Why and History, and the source that says it. */
class WhyScreens(
    private val pages: WhyPages,
    private val extras: TransactionExtras? = null,
) : Screens {
    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is TransactionRef -> ({ TransactionPage(pages, ref, extras) })
            is FileRowRef -> ({ SourcePage(pages, ref) { pages.fileRow(ref) } })
            is SourcePlaceRef -> ({ SourcePage(pages, ref) { pages.place(ref.leg, ref.line) } })
            is FactPlaceRef -> ({ SourcePage(pages, ref) { pages.factPlace(ref.fact) } })
            else -> null
        }
}
