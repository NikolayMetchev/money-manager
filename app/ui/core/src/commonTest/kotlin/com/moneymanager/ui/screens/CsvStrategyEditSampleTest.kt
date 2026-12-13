package com.moneymanager.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.CsvImportId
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
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.createCsvImport
import com.moneymanager.importengineapi.createCsvStrategy
import com.moneymanager.localsettings.MemoryLocalSettings
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.tasks.Progress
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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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

    @Test
    fun aFileIsDeletedAndAnotherImportedAndUnimported() {
        runMoneyManagerComposeUiTest {
            var spare = CsvImportId(Uuid.NIL)
            runBlocking {
                val engine = repositories.importEngine
                engine.createCsvStrategy(strategy())
                repositories.settingsRepository.setSetupWizardCompleted(true)
                repositories.settingsRepository.setDefaultCurrencyId(
                    repositories.currencyRepository
                        .getAllCurrencies()
                        .first()
                        .first()
                        .id,
                )
                engine.createCsvImport(
                    "statement.csv",
                    columns,
                    listOf(
                        listOf("01/02/2026", "Tea Shop", "-3.50", "GBP"),
                        listOf("02/02/2026", "Cake Shop", "lots", "GBP"),
                    ),
                    "c",
                    Instant.fromEpochMilliseconds(0),
                )
                spare =
                    engine.createCsvImport(
                        "spare.csv",
                        columns,
                        listOf(listOf("01/02/2026", "Tea Shop", "-1.00", "GBP")),
                        "d",
                        Instant.fromEpochMilliseconds(0),
                    )
            }
            var deleteFails = true
            val engine =
                object : ImportEngine by repositories.importEngine {
                    override suspend fun import(
                        batch: ImportBatch,
                        onProgress: (suspend (Progress) -> Unit)?,
                        batchSize: Int,
                    ): ImportResult {
                        check(!deleteFails || batch.csvImportMutations.none { it is CsvImportMutation.Delete }) { "disk full" }
                        return repositories.importEngine.import(batch, onProgress, batchSize)
                    }
                }
            val services = repositories.toAppServices(engine)
            val uiState = UiStateStore(MemoryLocalSettings()).apply { put("lastScreen", Screen.serializer(), Screen.Imports()) }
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

            // A file never imported can be deleted, after a confirmation that can be cancelled.
            openFile("spare.csv")
            waitUntilAtLeastOneExists(hasText("Delete") and isEnabled(), timeoutMillis = 20_000)
            onNodeWithText("Delete").performClick()
            waitUntilAtLeastOneExists(hasText("Delete Import?"), timeoutMillis = 20_000)
            onNodeWithText("Cancel").performClick()
            waitForIdle()
            assertNotNull(storedImport(spare))
            onNodeWithText("Delete").performClick()
            waitUntilAtLeastOneExists(hasText("Delete Import?"), timeoutMillis = 20_000)
            onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
            // A delete that fails says why and leaves the dialog open.
            waitUntilAtLeastOneExists(hasText("Delete failed: disk full"), timeoutMillis = 20_000)
            deleteFails = false
            onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
            waitUntilDoesNotExist(hasText("Delete Import?"), timeoutMillis = 20_000)
            waitForIdle()
            waitUntil(timeoutMillis = 20_000) { storedImport(spare) == null }

            openFile("statement.csv")
            waitUntilAtLeastOneExists(hasText("Apply Strategy") and isEnabled(), timeoutMillis = 20_000)
            onNodeWithText("Apply Strategy").performClick()
            waitUntilAtLeastOneExists(hasText("Import 1 Transfers") and isEnabled(), timeoutMillis = 20_000)
            onNodeWithText("Import 1 Transfers").performClick()

            waitUntilAtLeastOneExists(hasText("Unimport") and isEnabled(), timeoutMillis = 20_000)
            assertEquals(1, transferCount())
            onNodeWithText("Unimport").performClick()
            waitUntilAtLeastOneExists(hasText("Unimport statement.csv?"), timeoutMillis = 20_000)
            waitUntilAtLeastOneExists(hasText("Unimport") and hasAnyAncestor(isDialog()) and isEnabled(), timeoutMillis = 20_000)
            onNode(hasText("Unimport") and hasAnyAncestor(isDialog())).performClick()
            waitUntilDoesNotExist(hasText("Unimport statement.csv?"), timeoutMillis = 20_000)
            waitForIdle()
            waitUntil(timeoutMillis = 20_000) { transferCount() == 0 }

            // Its history still names the file, so it can't be deleted and the screen says why.
            waitUntilAtLeastOneExists(hasText("This file can't be deleted", substring = true), timeoutMillis = 20_000)
            onNodeWithText("Delete").assertIsNotEnabled()
        }
    }

    private fun storedImport(id: CsvImportId) = runBlocking { repositories.csvImportRepository.getImport(id).first() }

    private fun transferCount() =
        runBlocking {
            repositories.transactionRepository
                .getTransactionsByDateRange(Instant.fromEpochMilliseconds(0), Instant.parse("2030-01-01T00:00:00Z"))
                .first()
                .size
        }

    /** The file list is lazy, so a card below the window only exists once scrolled to. */
    private fun ComposeUiTest.openFile(name: String) {
        val card = hasText(name, substring = true)
        waitUntil(timeoutMillis = 20_000) {
            runCatching { onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(card) }.isSuccess
        }
        onNode(card).performClick()
    }
}
