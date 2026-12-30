package com.moneymanager.presenter.why

import com.moneymanager.presenter.core.PageRef
import com.moneymanager.query.RowPosition

/** The source of one line, open at the place. [leg] is the amount that rests on it, and null if none does. */
data class SourcePlaceRef(
    val leg: Long?,
    val line: Long,
) : PageRef

/** A source file open at one of the rows that contributed to a transaction. */
data class FileRowRef(
    val source: Long,
    val row: RowPosition,
) : PageRef
