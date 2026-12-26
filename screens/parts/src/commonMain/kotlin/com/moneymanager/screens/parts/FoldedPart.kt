package com.moneymanager.screens.parts

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable

/** A part of a page that is opened in place, such as "Why". It [says] what is inside while it is closed. */
class FoldedPart(
    val says: String = "",
    val content: @Composable ColumnScope.() -> Unit,
)
