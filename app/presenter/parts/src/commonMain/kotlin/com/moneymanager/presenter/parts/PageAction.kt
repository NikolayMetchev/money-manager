package com.moneymanager.presenter.parts

/** Something that can be done on a page. It is shown, and can't be chosen, while not [enabled]. */
data class PageAction(
    val label: String,
    val enabled: Boolean = true,
    /** It saves to the database, or opens what only saves, so it can't be chosen while the database is locked. */
    val writes: Boolean = false,
    val run: () -> Unit,
)
