package com.moneymanager.ui.foundation

import androidx.compose.runtime.Composable
import com.moneymanager.presenter.core.Place

/** A place and the only content available until the app can return to normal navigation. */
class RequiredPlace(
    val place: Place,
    val content: @Composable () -> Unit,
)
