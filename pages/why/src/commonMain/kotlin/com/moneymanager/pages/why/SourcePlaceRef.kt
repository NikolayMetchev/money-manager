package com.moneymanager.pages.why

import com.moneymanager.pages.frame.PageRef

/** The source of one line that supports an amount, open at the place. */
data class SourcePlaceRef(
    val leg: Long,
    val line: Long,
) : PageRef
