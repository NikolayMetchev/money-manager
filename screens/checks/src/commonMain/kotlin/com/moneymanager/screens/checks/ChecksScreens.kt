package com.moneymanager.screens.checks

import com.moneymanager.pages.checks.ChecksPages
import com.moneymanager.pages.checks.OwnCheck
import com.moneymanager.pages.checks.OwnCheckRef
import com.moneymanager.pages.checks.UncheckedRef
import com.moneymanager.pages.frame.BalanceCheckRef
import com.moneymanager.pages.frame.ComparedEventRef
import com.moneymanager.pages.frame.ComparisonRef
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens

/** The Checks place: what was compared, and the page of each. */
class ChecksScreens(
    private val pages: ChecksPages,
    private val ownCheck: OwnCheck? = null,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.CHECKS) ({ ChecksListPane(pages, ownCheck) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is BalanceCheckRef -> ({ BalancePane(pages, ref) })
            is ComparisonRef -> ({ ComparisonPane(pages, ref) })
            is ComparedEventRef -> ({ EventPane(pages, ref) })
            UncheckedRef -> ({ UncheckedPane(pages) })
            OwnCheckRef -> ownCheck?.let { check -> ({ OwnCheckPane(check) }) }
            else -> null
        }
}
