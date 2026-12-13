package com.moneymanager.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.csvstrategy.AccountFromRulesMapping
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.CurrencyLookupMapping
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedTimezoneMapping
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountNaming
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import com.moneymanager.importengineapi.createCsvImport
import com.moneymanager.importengineapi.createCsvStrategy
import com.moneymanager.localsettings.MemoryLocalSettings
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.test.database.DbTest
import com.moneymanager.ui.MoneyManagerApp
import com.moneymanager.ui.foundation.LocalUiStateStore
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Editing a strategy opens the editor straight away; a sample file is chosen only where a field reads one (#1765). */
@OptIn(ExperimentalTestApi::class)
class CsvStrategyEditSampleTest : DbTest() {
    @BeforeTest
    fun openDatabase() = runTest { openTestDatabase() }

    private val columns = listOf("Date", "Payee", "Amount", "Currency")

    private fun strategy(): CsvImportStrategy {
        val timestamp = Instant.fromEpochMilliseconds(1_000)
        return CsvImportStrategy(
            id = CsvImportStrategyId(Uuid.random()),
            name = "Tea Bank",
            config =
                CsvStrategyConfig(
                    identificationColumns = columns.toSet(),
                    fieldMappings =
                        mapOf(
                            TransferField.SOURCE_ACCOUNT to AccountFromRulesMapping(TransferField.SOURCE_ACCOUNT),
                            TransferField.TARGET_ACCOUNT to AccountFromRulesMapping(TransferField.TARGET_ACCOUNT),
                            TransferField.TIMESTAMP to
                                DateTimeParsingMapping(TransferField.TIMESTAMP, dateColumnName = "Date", dateFormat = "dd/MM/yyyy"),
                            TransferField.DESCRIPTION to DirectColumnMapping(TransferField.DESCRIPTION, ValueExpr(listOf("Payee"))),
                            TransferField.AMOUNT to
                                AmountParsingMapping(TransferField.AMOUNT, mode = AmountMode.SINGLE_COLUMN, amountColumnName = "Amount"),
                            TransferField.CURRENCY to CurrencyLookupMapping(TransferField.CURRENCY, ValueExpr(listOf("Currency"))),
                            TransferField.TIMEZONE to HardCodedTimezoneMapping(TransferField.TIMEZONE, "Europe/London"),
                        ),
                    rules =
                        listOf(
                            StrategyRule
                                .accounts(
                                    AccountSide.SOURCE,
                                    listOf(AccountNaming(value = ValueExpr(listOf("Currency")), name = "Tea Bank")),
                                ),
                            StrategyRule.accounts(AccountSide.TARGET, listOf(AccountNaming(value = ValueExpr(listOf("Payee"))))),
                        ),
                ),
            createdAt = timestamp,
            updatedAt = timestamp,
        )
    }

    @Test
    fun editingAStrategyAsksForNoFileAndOffersMatchingSamples() {
        runMoneyManagerComposeUiTest {
            runBlocking {
                val engine = repositories.importEngine
                engine.createCsvStrategy(strategy())
                val modified = Instant.fromEpochMilliseconds(0)
                engine.createCsvImport("matching.csv", columns, listOf(listOf("01/02/2026", "Tea Shop", "-3.50", "GBP")), "a", modified)
                engine.createCsvImport("other.csv", listOf("When", "What"), listOf(listOf("today", "tea")), "b", modified)
                repositories.settingsRepository.setSetupWizardCompleted(true)
                repositories.settingsRepository.setDefaultCurrencyId(
                    repositories.currencyRepository
                        .getAllCurrencies()
                        .first()
                        .first()
                        .id,
                )
            }
            val services = repositories.toAppServices(repositories.importEngine)
            val uiState = UiStateStore(MemoryLocalSettings()).apply { put("lastScreen", Screen.serializer(), Screen.CsvStrategies) }
            setContent {
                CompositionLocalProvider(LocalUiStateStore provides uiState) {
                    MoneyManagerApp(
                        appVersion = AppVersion("test"),
                        databaseLocation = DbLocation("test"),
                        services = services,
                        onRequestSwitchDatabase = {},
                    )
                }
            }

            // The pencil opens the editor itself, not a file picker.
            waitUntilAtLeastOneExists(hasText("Tea Bank"), timeoutMillis = 20_000)
            onNodeWithText("✏️").performClick()
            waitUntilAtLeastOneExists(hasText("Edit Import Strategy"), timeoutMillis = 20_000)

            // With no sample the saved mappings are still there, and the sample is offered where it's read.
            waitUntilAtLeastOneExists(hasText("Choose sample file…"), timeoutMillis = 20_000)
            onNodeWithText("Choose sample file…").performClick()

            // Only the file the strategy matches is listed, until the others are asked for.
            waitUntilAtLeastOneExists(hasText("matching.csv"), timeoutMillis = 20_000)
            onNodeWithText("other.csv").assertDoesNotExist()
            onNodeWithText("Show files that don't match").performClick()
            waitUntilAtLeastOneExists(hasText("other.csv"), timeoutMillis = 20_000)

            onNodeWithText("matching.csv").performClick()
            waitUntilAtLeastOneExists(hasTextExactly("Sample: matching.csv"), timeoutMillis = 20_000)
        }
    }
}
