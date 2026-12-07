package com.moneymanager.test.database

import com.moneymanager.cryptodata.BundledCryptoCatalog
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.database.sql.entitySource.EntitySourceWriteQueries
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.ApiCredentialId
import com.moneymanager.domain.model.CryptoRegistry
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importer.MatchSyncCheck
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.time.Instant

open class DbTest {
    protected lateinit var database: MoneyManagerDatabaseWrapper
    private lateinit var testDbLocation: DbLocation
    protected lateinit var repositories: DatabaseComponent
    protected lateinit var entitySourceQueries: EntitySourceWriteQueries

    /**
     * Override (= true) in tests that exercise the built-in strategies/pass-throughs. Fresh databases
     * no longer seed them (they are installed on demand from the strategy-library catalog), so opting
     * in installs all of them through the engine before the test body runs.
     */
    protected open val installBuiltInStrategies: Boolean = false

    /**
     * Runs [testBody] against a fresh test database. The database opens inside the test rather than in a
     * `@BeforeTest`, as the browser's test runner doesn't wait for a `@BeforeTest`'s result (only `@AfterTest` follows
     * the test's own).
     */
    protected fun runDbTest(testBody: suspend TestScope.() -> Unit): TestResult =
        runTest {
            openTestDatabase()
            testBody()
        }

    protected suspend fun openTestDatabase() {
        testDbLocation = createTestDatabaseLocation()
        database = createTestDatabaseManager().openDatabase(testDbLocation)
        // Every sync a test runs also matches the whole database and fails if the two disagree (#1712).
        repositories = openDatabaseComponent(database, matchSyncCheck = MatchSyncCheck.COMPARE_WITH_WHOLE)
        entitySourceQueries = database.entitySourceWriteQueries
        if (installBuiltInStrategies) {
            // Built-ins read the catalog's aliases (Kraken's XXBT, Koinly's KNCL), as they do in the app.
            CryptoRegistry.install(BundledCryptoCatalog)
            repositories.installBuiltInCsvStrategies()
            repositories.installBuiltInApiStrategies()
            repositories.installBuiltInPassThroughs()
        }
    }

    @AfterTest
    fun cleanup() {
        CryptoRegistry.resetForTest()
        if (::testDbLocation.isInitialized) deleteTestDatabase(testDbLocation)
    }

    /**
     * The connection row for the installed API strategy named [strategyName], created on first use. API
     * secrets live in the credential vault, so tests that drive a download pass the token directly.
     */
    protected suspend fun apiConnection(
        strategyName: String,
        createdAt: Instant,
    ): ApiCredentialId {
        val strategy =
            repositories.apiImportStrategyRepository
                .getAllStrategies()
                .first()
                .single { it.name == strategyName }
        return repositories.apiSessionRepository.ensureCredential(strategy.id, createdAt)
    }

    /**
     * Helper to create a transfer in tests.
     * Uses SampleGenerator source type for test data.
     * Returns the created transfer with its database-generated ID.
     */
    protected suspend fun createTransfer(transfer: Transfer): Transfer {
        repositories.transactionRepository.createTransfers(
            transfers = listOf(transfer),
            sources = listOf(Source.SampleGenerator),
        )
        // Query back the created transfer by its details (timestamp + description should be unique enough for tests)
        val allTransfers =
            repositories.transactionRepository
                .getTransactionsByDateRange(
                    startDate = transfer.timestamp,
                    endDate = transfer.timestamp,
                ).first()
        return allTransfers.first { it.description == transfer.description }
    }

    /**
     * Records [transfer] as a person's entry, through the engine: unlike [createTransfer], it is an observation, so the
     * matcher sees it as another source's record of the movement. Returns its transaction's id.
     */
    protected suspend fun createRecordedTransfer(transfer: Transfer): TransferId {
        repositories.importEngine.import(
            ImportBatch(
                transfers =
                    listOf(
                        ImportTransfer(
                            source = Source.Manual,
                            fromAccount = AccountRef.Existing(transfer.sourceAccountId),
                            toAccount = AccountRef.Existing(transfer.targetAccountId),
                            timestamp = transfer.timestamp,
                            description = transfer.description,
                            amount = transfer.amount,
                        ),
                    ),
            ),
        )
        return repositories.transactionRepository
            .getTransactionsByDateRange(startDate = transfer.timestamp, endDate = transfer.timestamp)
            .first()
            .first { it.description == transfer.description }
            .id
    }
}
