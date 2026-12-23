package com.moneymanager.ui.test

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.database.DatabaseManager
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.importdirectory.ImportDirectory
import com.moneymanager.importfilesource.ImportFileSourceFactory
import com.moneymanager.importfilesource.source.ImportFileSource
import com.moneymanager.presenter.error.GlobalSchemaErrorState
import com.moneymanager.ui.MoneyManagerApp
import com.moneymanager.ui.components.DatabaseSchemaErrorDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private sealed interface TestDatabaseState {
    data object Loading : TestDatabaseState

    data class Loaded(
        val location: DbLocation,
        val databaseComponent: DatabaseComponent,
    ) : TestDatabaseState

    data class Error(
        val location: DbLocation,
        val error: Throwable,
    ) : TestDatabaseState
}

/** Like the desktop app, the tests offer import folders (and so the Files tab's directories panel), but never open one. */
private object NoFolderAccess : ImportFileSourceFactory {
    override suspend fun create(directory: ImportDirectory): ImportFileSource = error("UI tests don't open import folders")
}

/**
 * Test wrapper composable that handles database opening and calls MoneyManagerApp.
 * This provides the same interface as the old MoneyManagerApp that handled database loading.
 */
internal object MoneyManagerTestApp {
    @Composable
    operator fun invoke(
        databaseManager: DatabaseManager,
        appVersion: AppVersion,
        completeSetupWizard: Boolean = true,
        importFileSourceFactory: ImportFileSourceFactory? = NoFolderAccess,
    ) {
        val scope = rememberCoroutineScope()
        var databaseState by remember { mutableStateOf<TestDatabaseState>(TestDatabaseState.Loading) }

        suspend fun openAndPrimeDatabase(location: DbLocation): TestDatabaseState.Loaded {
            val database = databaseManager.openDatabase(location)
            val component = openDatabaseComponent(database)
            // Force initialization of all lazy properties to detect schema errors early
            component.deviceId
            // Set a default currency to avoid the init dialog blocking E2E tests
            val currencies = component.currencyRepository.getAllCurrencies().first()
            val defaultCurrencyId = component.settingsRepository.getDefaultCurrencyId().first()
            if (currencies.isNotEmpty() && defaultCurrencyId == null) {
                component.settingsRepository.setDefaultCurrencyId(currencies.first().id)
            }
            // Likewise mark setup done, so the wizard doesn't take over the screen in tests that aren't
            // about it. The setup-wizard test opts out.
            if (completeSetupWizard) {
                component.settingsRepository.setSetupWizardCompleted(true)
            }
            return TestDatabaseState.Loaded(location, component)
        }

        fun Throwable.rethrowIfCancellation() {
            if (this is CancellationException) throw this
        }

        LaunchedEffect(Unit) {
            val location = databaseManager.getDefaultLocation()
            try {
                databaseState = openAndPrimeDatabase(location)
            } catch (expected: Exception) {
                expected.rethrowIfCancellation()
                databaseState = TestDatabaseState.Error(location, expected)
            }
        }

        // Observe global schema error state from Flow collection error handlers
        val globalSchemaError by GlobalSchemaErrorState.schemaError.collectAsState()

        // Determine which error to show - prioritize global errors (runtime) over local (startup)
        val effectiveSchemaError: Pair<DbLocation, Throwable>? =
            globalSchemaError?.let { error ->
                val location =
                    (databaseState as? TestDatabaseState.Loaded)?.location
                        ?: databaseManager.getDefaultLocation()
                location to error
            } ?: (databaseState as? TestDatabaseState.Error)?.let { it.location to it.error }

        when (val state = databaseState) {
            is TestDatabaseState.Loaded -> {
                val dc = state.databaseComponent
                MoneyManagerApp(
                    appVersion = appVersion,
                    databaseLocation = state.location,
                    services = dc.toAppServices(dc.importEngine),
                    onRequestSwitchDatabase = {},
                    importFileSourceFactory = importFileSourceFactory,
                )
            }

            is TestDatabaseState.Loading -> {
                // Loading...
            }

            is TestDatabaseState.Error -> {
                // Error dialog is shown below
            }
        }

        // Show database schema error dialog if there's an error
        effectiveSchemaError?.let { [location, error] ->
            DatabaseSchemaErrorDialog(
                databaseLocation = location.toString(),
                error = error,
                onBackupAndCreateNew = {
                    // Immediately clear the error state to hide the dialog
                    databaseState = TestDatabaseState.Loading
                    GlobalSchemaErrorState.clearError()
                    scope.launch {
                        try {
                            databaseManager.backupDatabase(location)
                            databaseManager.deleteDatabase(location)
                            databaseState = openAndPrimeDatabase(location)
                        } catch (expected: Exception) {
                            expected.rethrowIfCancellation()
                            databaseState = TestDatabaseState.Error(location, expected)
                        }
                    }
                },
                onDeleteAndCreateNew = {
                    // Immediately clear the error state to hide the dialog
                    databaseState = TestDatabaseState.Loading
                    GlobalSchemaErrorState.clearError()
                    scope.launch {
                        try {
                            databaseManager.deleteDatabase(location)
                            databaseState = openAndPrimeDatabase(location)
                        } catch (expected: Exception) {
                            expected.rethrowIfCancellation()
                            databaseState = TestDatabaseState.Error(location, expected)
                        }
                    }
                },
            )
        }
    }
}
