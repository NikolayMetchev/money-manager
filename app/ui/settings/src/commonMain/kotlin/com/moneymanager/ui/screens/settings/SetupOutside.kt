package com.moneymanager.ui.screens.settings

import com.moneymanager.importdirectory.Change
import com.moneymanager.presenter.imports.ReviewRef

/** What Set-up needs from the rest of the app. Null callers leave out what needs it. */
class SetupOutside(
    /** Downloads what is new of one connection, by name, for a report. */
    val download: (connection: String) -> Unit,
    /** Shows a report of what a change would do, such as adding a list of names, to confirm. */
    val review: (title: String, make: suspend () -> Change) -> ReviewRef,
    /** Puts text on the clipboard. */
    val copy: (String) -> Unit,
    /** Whether this device has folders that can be looked through. */
    val diskFolders: Boolean = true,
)
