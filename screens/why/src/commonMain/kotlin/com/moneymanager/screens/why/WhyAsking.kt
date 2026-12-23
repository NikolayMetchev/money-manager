package com.moneymanager.screens.why

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.moneymanager.pages.why.WhyAction
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.rememberAsking

/** What a page of Why or History asks for, of one payment. */
class WhyAsking internal constructor(
    private val pages: WhyPages,
    private val transaction: Long,
    private val asking: Asking,
    private val lockedNow: () -> String?,
) {
    val busy: Boolean get() = asking.busy

    /** Why nothing can be saved now, or null. */
    val locked: String? get() = lockedNow()

    /** Whether what can be done can be chosen: it is shown either way. */
    val offered: Boolean get() = !busy && locked == null

    fun ask(action: WhyAction) = asking.ask { pages.ask(transaction, action) }
}

@Composable
fun rememberWhyAsking(
    pages: WhyPages,
    transaction: Long,
    locked: () -> String? = { null },
): WhyAsking {
    val asking = rememberAsking(transaction)
    return remember(pages, transaction, asking, locked) { WhyAsking(pages, transaction, asking, locked) }
}
