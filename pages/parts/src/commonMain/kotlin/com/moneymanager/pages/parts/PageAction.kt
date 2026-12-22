package com.moneymanager.pages.parts

/** Something that can be done on a page. It is shown, and can't be chosen, while not [enabled], as when locked. */
data class PageAction(
    val label: String,
    val enabled: Boolean = true,
    val run: () -> Unit,
)
