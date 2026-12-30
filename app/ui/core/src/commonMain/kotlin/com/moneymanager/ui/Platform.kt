package com.moneymanager.ui

import androidx.compose.runtime.Composable
import com.moneymanager.ui.screens.database.DatabaseOutside

/**
 * What the screens need from the device they run on, and from the front end that it was started as. A device that lacks
 * something leaves it out, and so what needs it isn't offered. What the app's graph needs is its `AppParams`.
 */
class Platform(
    /** The currency of the device's country, such as `GBP`, if it says. */
    val currency: String?,
    /** The device's file dialogs. */
    val files: @Composable () -> DatabaseOutside,
    /** Whether the device has folders that can be looked through. */
    val diskFolders: Boolean = true,
    /** Whether the wizard asks for connections. Not where most providers refuse to be asked. */
    val wizardConnections: Boolean = true,
    /** Shows the platform startup screen while another ledger opens. */
    val openingSplash: () -> AutoCloseable? = { null },
)
