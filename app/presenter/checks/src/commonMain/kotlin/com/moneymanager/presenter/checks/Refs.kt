package com.moneymanager.presenter.checks

import com.moneymanager.presenter.core.PageRef

/** Our accounts that no statement gives a balance for. */
data object UncheckedRef : PageRef

/** What the app's own check found. */
data object OwnCheckRef : PageRef
