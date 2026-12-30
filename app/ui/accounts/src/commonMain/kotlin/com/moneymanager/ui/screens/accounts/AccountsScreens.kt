package com.moneymanager.ui.screens.accounts

import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.accounts.AddAccountRef
import com.moneymanager.presenter.accounts.MergeRef
import com.moneymanager.presenter.accounts.OrderRef
import com.moneymanager.presenter.accounts.ThroughRef
import com.moneymanager.presenter.accounts.UnidentifiedRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import com.moneymanager.ui.screens.why.EntityEvidence

/** The Accounts place: the list of accounts, the page of each, its orders and merging two. */
class AccountsScreens(
    private val pages: AccountsPages,
    private val evidence: EntityEvidence,
    private val runs: Runs,
    private val extras: AccountExtras? = null,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.ACCOUNTS) ({ AccountListPane(pages) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is AccountRef -> ({ AccountPane(pages, evidence, ref, extras, runs) })
            is UnidentifiedRef -> ({ UnidentifiedPane(pages, ref) })
            is MergeRef -> ({ MergePane(pages, ref) })
            is ThroughRef -> ({ ThroughPane(pages, ref) })
            is OrderRef -> ({ OrderPane(pages, ref) })
            AddAccountRef -> ({ AddAccountPane(pages) })
            else -> null
        }
}
