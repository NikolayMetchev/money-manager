package com.moneymanager.pages.sources

import com.moneymanager.pages.frame.PageRef

/** The page of a source. */
data class SourceRef(
    val source: Long,
) : PageRef

/** The report of what is being added, or was. There is one at a time. */
data object ReportRef : PageRef
