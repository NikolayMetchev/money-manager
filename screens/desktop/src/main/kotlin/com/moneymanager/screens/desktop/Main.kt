package com.moneymanager.screens.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.moneymanager.core.session.defaultDatabaseFile
import com.moneymanager.screens.frame.AppFrame

/** The v2 app on a computer. It names its database in the title, as it can be open beside version 1. */
fun main() =
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Money Manager 2: ${defaultDatabaseFile().name}",
            state = rememberWindowState(width = 1000.dp, height = 700.dp),
        ) {
            AppFrame()
        }
    }
