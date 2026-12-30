package com.moneymanager.presenter.imports

import com.moneymanager.presenter.core.FilteredByPerson
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.WholeWidth
import com.moneymanager.query.SourceSpot

/** The page of a source. */
data class SourceRef(
    val source: Long,
) : PageRef

/** The page of a source, open at one of its rows or items. */
data class SourceRowRef(
    val source: Long,
    val at: SourceSpot,
) : PageRef

/** One stored API request and response, optionally opened from an item in it. */
data class SourceRequestRef(
    val source: Long,
    val request: Long,
    val path: String? = null,
) : PageRef

/** The report of what is being added, or was. There is one at a time. */
data object ReportRef : PageRef

/** For which days there are sources for each account, and where there are holes. */
data object CoverageRef : PageRef, FilteredByPerson

/** The files of one comparison, shown apart from the rest. */
data class ComparisonFilesRef(
    val comparison: String,
) : PageRef

/** The text of a PDF, to type what couldn't be read. */
data class TypingRef(
    val source: Long,
) : WholeWidth

/** Opens a waiting folder PDF in the pay form. */
data class TypeFolderPayRef(
    val folder: Long,
    val fileKey: String,
) : WholeWidth

/** The page of a folder that is looked through. */
data class FolderRef(
    val folder: Long,
) : PageRef

/** A background edit's own report in To do. */
data class ReviewRef(
    val id: Long,
) : PageRef
