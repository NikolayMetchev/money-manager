package com.moneymanager.ui.screens.reconciliation

import com.moneymanager.presenter.checks.ChecksPages
import com.moneymanager.presenter.checks.OwnCheck
import com.moneymanager.presenter.checks.OwnCheckRef
import com.moneymanager.presenter.checks.UncheckedRef
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.ComparedEventRef
import com.moneymanager.presenter.core.ComparisonRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens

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
