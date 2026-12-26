package com.moneymanager.pages.checks

import com.moneymanager.pages.frame.PageRef

/** Our accounts that no statement gives a balance for. */
data object UncheckedRef : PageRef

/** What the app's own check found. */
data object OwnCheckRef : PageRef
