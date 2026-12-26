package com.moneymanager.pages.sources

import com.moneymanager.pages.frame.FilteredByPerson
import com.moneymanager.pages.frame.PageRef

/** The page of a source. */
data class SourceRef(
    val source: Long,
) : PageRef

/** The report of what is being added, or was. There is one at a time. */
data object ReportRef : PageRef

/** For which days there are sources for each account, and where there are holes. */
data object CoverageRef : PageRef, FilteredByPerson

/** The files of one comparison, shown apart from the rest. */
data class ComparisonFilesRef(
    val comparison: String,
) : PageRef
