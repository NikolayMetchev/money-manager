package com.moneymanager.screens.shell

import com.moneymanager.core.cloud.CloudPasswordNeeded
import com.moneymanager.core.session.Startup
import com.moneymanager.pages.wizard.StartPages

/**
 * Opens what can be opened without asking, before anything is shown: [named], or the database opened last. Anything else
 * is chosen on the screen that the returned pages draw.
 */
suspend fun App.open(named: String? = null): StartPages {
    var gone: String? = null
    val startup = databases.startup(named)
    try {
        when (startup) {
            is Startup.Open -> {
                val _ = databases.open(startup.location)
            }

            is Startup.Create -> {
                val _ = databases.create(startup.location)
            }

            is Startup.Choose -> {
                gone = startup.gone
            }
        }
    } catch (_: CloudPasswordNeeded) {
        // It was removed from this device, and is taken from the cloud again like any other.
        gone = (startup as? Startup.Open)?.location
    }
    return StartPages(databases, cloud, platform.places, account, gone)
}
