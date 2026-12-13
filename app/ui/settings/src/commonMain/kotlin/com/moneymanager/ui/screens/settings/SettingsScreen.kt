package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.CryptoCatalogRefresher
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.HolidayCalendarReadRepository
import com.moneymanager.domain.repository.PersonReadRepository
import com.moneymanager.domain.repository.SettingsReadRepository
import com.moneymanager.domain.strategy.StrategyKey
import com.moneymanager.domain.strategy.StrategyLibrary
import com.moneymanager.importengineapi.setDefaultCurrency
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import com.moneymanager.presenter.error.rememberSchemaAwareCoroutineScope
import com.moneymanager.remotestorage.sync.RemoteDatabaseController
import com.moneymanager.remotestorage.sync.StrategySyncController
import com.moneymanager.ui.components.CurrencyPicker
import com.moneymanager.ui.components.SettingsSectionCard
import com.moneymanager.ui.foundation.DatabasePickerMode
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.foundation.rememberDatabaseLocationPicker
import kotlinx.coroutines.launch

@Composable
private fun DatabaseCard(
    currentDatabaseLocation: DbLocation,
    onRequestSwitchDatabase: (DbLocation) -> Unit,
) {
    val databasePicker = rememberDatabaseLocationPicker { location -> location?.let(onRequestSwitchDatabase) }

    SettingsSectionCard(title = "Database") {
        Text(
            text = "Current: $currentDatabaseLocation",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { databasePicker.launch(DatabasePickerMode.OPEN) },
                modifier = Modifier.weight(1f),
            ) {
                Text("Open Database…")
            }
            OutlinedButton(
                onClick = { databasePicker.launch(DatabasePickerMode.CREATE) },
                modifier = Modifier.weight(1f),
            ) {
                Text("Create New Database…")
            }
        }
    }
}

@Composable
fun SettingsScreen(
    currencyRepository: CurrencyReadRepository,
    settingsRepository: SettingsReadRepository,
    maintenance: Maintenance,
    currentDatabaseLocation: DbLocation,
    onRequestSwitchDatabase: (DbLocation) -> Unit,
    onReplaceDatabase: (DatabaseReplacement) -> Unit = {},
    onShowDbSizeBreakdown: () -> Unit = {},
    onRunSetupWizard: () -> Unit = {},
    remoteController: RemoteDatabaseController? = null,
    database: MoneyManagerDatabaseWrapper? = null,
    strategySyncController: StrategySyncController? = null,
    strategyLibrary: StrategyLibrary? = null,
    cryptoCatalogRefresher: CryptoCatalogRefresher? = null,
    appVersion: AppVersion? = null,
    accountRepository: AccountReadRepository? = null,
    categoryRepository: CategoryReadRepository? = null,
    personRepository: PersonReadRepository? = null,
    holidayCalendarRepository: HolidayCalendarReadRepository? = null,
    onStrategiesUpdated: (Set<StrategyKey>) -> Unit = {},
) {
    val importEngine = LocalImportEngine.current
    val scope = rememberSchemaAwareCoroutineScope()

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineMedium,
        )

        // Preferences Section
        val defaultCurrencyId by settingsRepository
            .getDefaultCurrencyId()
            .collectAsStateWithSchemaErrorHandling(initial = null)

        SettingsSectionCard(title = "Preferences") {
            CurrencyPicker(
                selectedCurrencyId = defaultCurrencyId,
                onCurrencySelected = { currencyId ->
                    scope.launch {
                        importEngine.setDefaultCurrency(currencyId)
                    }
                },
                label = "Default Currency",
                currencyRepository = currencyRepository,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(
                text =
                    "The setup wizard walks you through currency and location, import strategies, strategy sync, " +
                        "import folders and API connections.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onRunSetupWizard) { Text("Run setup wizard") }
        }

        holidayCalendarRepository?.let { repository ->
            HolidayCalendarsCard(holidayCalendarRepository = repository, settingsRepository = settingsRepository)
        }

        // Database Section
        DatabaseCard(
            currentDatabaseLocation = currentDatabaseLocation,
            onRequestSwitchDatabase = onRequestSwitchDatabase,
        )

        CredentialsCard()

        // Cloud Storage Section (only when the remote-sync dependencies are wired in)
        if (remoteController != null && database != null) {
            CloudStorageCard(
                controller = remoteController,
                database = database,
                currentDatabaseLocation = currentDatabaseLocation,
                onRequestSwitchDatabase = onRequestSwitchDatabase,
                onReplaceDatabase = onReplaceDatabase,
            )
        }

        // Strategy Library Section — independent of the database's own cloud binding.
        val canSyncStrategies = strategySyncController != null && strategyLibrary != null && appVersion != null
        val hasStrategyRepositories = accountRepository != null && categoryRepository != null && personRepository != null
        if (canSyncStrategies && hasStrategyRepositories) {
            StrategyCloudCard(
                onStrategiesUpdated = onStrategiesUpdated,
                controller = strategySyncController,
                library = strategyLibrary,
                appVersion = appVersion,
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                currencyRepository = currencyRepository,
                personRepository = personRepository,
            )
        }

        MaintenanceCard(
            maintenance = maintenance,
            showSizeBreakdown = database != null,
            onShowDbSizeBreakdown = onShowDbSizeBreakdown,
        )

        cryptoCatalogRefresher?.let { CryptoCatalogCard(it) }

        SampleDataCard(currencyRepository = currencyRepository, maintenance = maintenance)
    }
}
