package com.moneymanager.pages.why

import com.moneymanager.pages.frame.PageRef

/** The source of one line, open at the place. [leg] is the amount that rests on it, and null if none does. */
data class SourcePlaceRef(
    val leg: Long?,
    val line: Long,
) : PageRef
