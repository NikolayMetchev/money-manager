package com.moneymanager.screens.frame

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.moneymanager.pages.frame.Appearance
import com.moneymanager.screens.parts.MoneyTheme
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** What is shown instead of the app when it can't start: why, and what the error said of itself, if anything. */
@Composable
fun ErrorScreen(
    message: String,
    details: String? = null,
    appearance: Appearance = Appearance.SYSTEM,
) {
    MoneyTheme(appearance) {
        Surface(Modifier.fillMaxSize()) {
            PageColumn {
                PageHeading("Money Manager could not start")
                Words(message, style = Theme.type.name)
                if (details != null) {
                    Section("Details") {
                        Words(shortened(details), style = Theme.type.small, color = Theme.colours.quiet)
                    }
                }
            }
        }
    }
}
