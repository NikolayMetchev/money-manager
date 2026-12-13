package com.moneymanager.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.screens.settings.DatabaseSizeBreakdownScreen
import com.moneymanager.ui.screens.settings.SettingsScreen

/** Settings and the database size breakdown it opens. */
internal fun settingsEntries(
    entries: EntryProviderScope<NavKey>,
    app: AppNavigationContext,
) {
    val services = app.host.services
    entries.entry<Screen.Settings> {
        app.resetViewedIds()
        SettingsScreen(
            onStrategiesUpdated = app.reimportOffers.onStrategiesUpdated,
            currencyRepository = services.accounts.currencyRepository,
            settingsRepository = services.settings.settingsRepository,
            maintenance = services.imports.maintenance,
            currentDatabaseLocation = app.host.databaseLocation,
            onRequestSwitchDatabase = app.host.onRequestSwitchDatabase,
            onReplaceDatabase = app.host.onReplaceDatabase,
            onShowDbSizeBreakdown = {
                app.navigationHistory.navigateTo(Screen.DatabaseSizeBreakdown)
            },
            onRunSetupWizard = { app.viewState.setupWizardRequested = true },
            remoteController = app.host.remoteController,
            database = app.host.database,
            strategySyncController = app.host.strategySyncController,
            strategyLibrary = services.imports.strategyLibrary,
            cryptoCatalogRefresher = app.host.cryptoCatalogRefresher,
            appVersion = app.host.appVersion,
            holidayCalendarRepository = services.settings.holidayCalendarRepository,
            accountRepository = services.accounts.accountRepository,
            categoryRepository = services.accounts.categoryRepository,
            personRepository = services.people.personRepository,
        )
    }
    entries.entry<Screen.DatabaseSizeBreakdown> {
        app.resetViewedIds()
        val database = app.host.database
        if (database != null) {
            DatabaseSizeBreakdownScreen(
                database = database,
                onBack = { app.navigationHistory.navigateBack() },
            )
        } else {
            LaunchedEffect(Unit) { app.navigationHistory.navigateBack() }
        }
    }
}
