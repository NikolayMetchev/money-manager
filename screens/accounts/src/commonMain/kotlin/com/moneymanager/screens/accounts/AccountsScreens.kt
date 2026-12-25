package com.moneymanager.screens.accounts

import com.moneymanager.pages.accounts.AccountRef
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.pages.accounts.AddAccountRef
import com.moneymanager.pages.accounts.MergeRef
import com.moneymanager.pages.accounts.OrderRef
import com.moneymanager.pages.accounts.ThroughRef
import com.moneymanager.pages.accounts.UnidentifiedRef
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.Place
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.Screens
import com.moneymanager.screens.why.EntityEvidence

/** The Accounts place: the list of accounts, the page of each, its orders and merging two. */
class AccountsScreens(
    private val pages: AccountsPages,
    private val evidence: EntityEvidence,
    private val extras: AccountExtras? = null,
) : Screens {
    override fun list(place: Place): PaneContent? = if (place == Place.ACCOUNTS) ({ AccountListPane(pages) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is AccountRef -> ({ AccountPane(pages, evidence, ref, extras) })
            is UnidentifiedRef -> ({ UnidentifiedPane(pages, ref) })
            is MergeRef -> ({ MergePane(pages, ref) })
            is ThroughRef -> ({ ThroughPane(pages, ref) })
            is OrderRef -> ({ OrderPane(pages, ref) })
            AddAccountRef -> ({ AddAccountPane(pages) })
            else -> null
        }
}
