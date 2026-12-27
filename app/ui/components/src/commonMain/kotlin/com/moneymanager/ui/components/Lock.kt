package com.moneymanager.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.moneymanager.presenter.parts.PageAction

/**
 * Why the open database can't be changed, or null when it can. Every control that is told that it writes is greyed while
 * there is a reason, which the line above the page says.
 */
val LocalWriteLock = compositionLocalOf<String?> { null }

/** Whether something can be chosen: what [writes] can't be while the database is locked. */
@Composable
fun offered(writes: Boolean): Boolean = !writes || LocalWriteLock.current == null

/** Whether it can be chosen now. It is shown either way. */
val PageAction.choosable: Boolean
    @Composable get() = enabled && offered(writes)
