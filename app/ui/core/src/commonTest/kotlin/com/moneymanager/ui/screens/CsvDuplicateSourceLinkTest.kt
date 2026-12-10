@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.installBuiltInCsvStrategies
import com.moneymanager.test.database.reimports
import com.moneymanager.ui.screens.csv.CsvImportDetailScreen
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * A row of a file whose rows another file already imported is a duplicate, and its link opens the row that records the
 * transaction in that other file: never the duplicate itself, which a re-import can leave named as the creator.
 */
class CsvDuplicateSourceLinkTest {
    private var testDbLocation: DbLocation? = null

    @AfterTest
    fun cleanup() {
        testDbLocation?.let { deleteTestDatabase(it) }
    }

    private val headers =
        (
            "ID,Status,Direction,Created on,Finished on,Source fee amount,Source fee currency,Target fee amount," +
                "Target fee currency,Source name,Source amount (after fees),Source currency,Target name," +
                "Target amount (after fees),Target currency,Exchange rate,Reference,Batch,Created by,Category,Note"
        ).split(",")

    private val row =
        listOf(
            "CARD_TRANSACTION-3695047474",
            "COMPLETED",
            "OUT",
            "2026-04-20 11:39:52",
            "2026-04-20 11:39:52",
            "0.00",
            "EUR",
            "",
            "",
            "Holder",
            "22.10",
            "EUR",
            "Avolta - Tenerife",
            "22.10",
            "EUR",
            "1.0",
            "",
            "",
            "Holder",
            "General",
            "",
        )

    private suspend fun DatabaseComponent.importHistory(name: String): CsvImportId {
        val id =
            csvImportRepository.createImport(
                fileName = name,
                headers = headers,
                rows = listOf(row),
                fileChecksum = "$name-checksum",
                fileLastModified = Instant.fromEpochMilliseconds(1_700_000_000_000L),
            )
        bulkApplyCsv(
            imports = listOf(csvImportRepository.getImport(id).first()!!),
            sourceAccountOverride = null,
            strategies = csvImportStrategyRepository.getAllStrategies().first(),
            currencies = currencyRepository.getAllCurrencies().first(),
            accountMappingRepository = accountMappingRepository,
            accountRepository = accountRepository,
            csvImportRepository = csvImportRepository,
            maintenance = maintenanceService,
            importEngine = importEngine,
            onProgress = { },
        )
        return id
    }

    @Test
    fun aDuplicateRowLinksToTheRowInTheFileThatImportedIt() {
        testDbLocation = createTestDatabaseLocation()
        val [dc, imports] =
            runBlocking {
                val dc = openDatabaseComponent(createTestDatabaseManager().openDatabase(testDbLocation!!))
                dc.installBuiltInCsvStrategies()
                dc to listOf(dc.importHistory("transaction-history.csv"), dc.importHistory("transaction-history 2024.csv"))
            }
        val [first, second] = imports
        var opened: Pair<CsvImportId, Long>? = null
        runMoneyManagerComposeUiTest {
            setContent {
                MaterialTheme {
                    ProvideSchemaAwareScope {
                        CsvImportDetailScreen(
                            importId = second,
                            csvImportRepository = dc.csvImportRepository,
                            csvImportStrategyRepository = dc.csvImportStrategyRepository,
                            accountMappingRepository = dc.accountMappingRepository,
                            accountRepository = dc.accountRepository,
                            accountAttributeRepository = dc.accountAttributeRepository,
                            categoryRepository = dc.categoryRepository,
                            currencyRepository = dc.currencyRepository,
                            personRepository = dc.personRepository,
                            passThroughAccountRepository = dc.passThroughAccountRepository,
                            cryptoRepository = dc.cryptoRepository,
                            importDirectoryRepository = dc.importDirectoryRepository,
                            maintenance = dc.maintenanceService,
                            transferSourceRepository = dc.transferSourceRepository,
                            tradeRepository = dc.tradeRepository,
                            auditRepository = dc.auditRepository,
                            importEngine = dc.importEngine,
                            reimports = dc.reimports(),
                            onBack = {},
                            onDeleted = {},
                            onCsvSourceClick = { importId, rowIndex -> opened = importId to rowIndex },
                        )
                    }
                }
            }

            waitUntilAtLeastOneExists(hasText("Source ->"), timeoutMillis = 15_000)
            onNodeWithText("Source ->").performClick()
            waitUntil(timeoutMillis = 15_000) { opened != null }

            val firstRow =
                runBlocking {
                    dc.csvImportRepository
                        .getImportRows(first, limit = 1, offset = 0)
                        .single()
                        .rowIndex
                }
            assertEquals(first to firstRow, opened)
        }
    }
}
