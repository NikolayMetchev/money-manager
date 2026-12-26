package com.moneymanager.pages.checks

import com.moneymanager.pages.frame.PageRef

/** The page of a comparison. */
data class ComparisonRef(
    val comparison: String,
) : PageRef

/** One event of a comparison, by its record. */
data class ComparedEventRef(
    val comparison: String,
    val record: Long,
) : PageRef

/** Our accounts that no statement gives a balance for. */
data object UncheckedRef : PageRef
