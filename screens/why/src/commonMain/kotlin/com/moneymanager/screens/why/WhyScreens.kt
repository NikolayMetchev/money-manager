package com.moneymanager.screens.why

import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.TransactionRef
import com.moneymanager.pages.why.FactPlaceRef
import com.moneymanager.pages.why.SourcePlaceRef
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/** The page of a transaction with its Why and History, and the source that says it. */
class WhyScreens(
    private val pages: WhyPages,
    private val extras: TransactionExtras? = null,
) : Screens {
    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is TransactionRef -> ({ TransactionPage(pages, ref, extras) })
            is SourcePlaceRef -> ({ SourcePage(pages, ref) { pages.place(ref.leg, ref.line) } })
            is FactPlaceRef -> ({ SourcePage(pages, ref) { pages.factPlace(ref.fact) } })
            else -> null
        }
}
