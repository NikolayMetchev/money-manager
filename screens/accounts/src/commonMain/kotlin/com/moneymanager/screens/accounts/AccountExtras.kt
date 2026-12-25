package com.moneymanager.screens.accounts

import androidx.compose.runtime.Composable
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.screens.frame.PaneScope

/** A place that has more to say of some accounts, such as Pay, adds its way there to their page with this. */
interface AccountExtras {
    @Composable
    fun PaneScope.actionsOf(account: Long): List<PageAction>
}
