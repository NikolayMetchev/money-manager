package com.moneymanager.ui.screens.why

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.moneymanager.presenter.why.WhyAction
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.rememberAsking

/** What a page of Why or History asks for, of one payment, or of no payment on the page of anything else. */
class WhyAsking internal constructor(
    private val pages: WhyPages,
    private val transaction: Long?,
    private val asking: Asking,
) {
    val busy: Boolean get() = asking.busy

    fun ask(action: WhyAction) = asking.ask { pages.ask(transaction, action) }
}

@Composable
fun rememberWhyAsking(
    pages: WhyPages,
    transaction: Long?,
): WhyAsking {
    val asking = rememberAsking(transaction)
    return remember(pages, transaction, asking) { WhyAsking(pages, transaction, asking) }
}
