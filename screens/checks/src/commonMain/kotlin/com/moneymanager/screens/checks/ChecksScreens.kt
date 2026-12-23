package com.moneymanager.screens.checks

import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.checks.ComparedEventRef
import com.moneymanager.pages.checks.ComparisonRef
import com.moneymanager.pages.checks.UncheckedRef
import com.moneymanager.pages.frame.BalanceCheckRef
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/** The Checks place: what was compared, and the page of each. */
class ChecksScreens(
    private val pages: ChecksPages,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.CHECKS) ({ ChecksListPane(pages) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is BalanceCheckRef -> ({ BalancePane(pages, ref) })
            is ComparisonRef -> ({ ComparisonPane(pages, ref) })
            is ComparedEventRef -> ({ EventPane(pages, ref) })
            UncheckedRef -> ({ UncheckedPane(pages) })
            else -> null
        }
}
