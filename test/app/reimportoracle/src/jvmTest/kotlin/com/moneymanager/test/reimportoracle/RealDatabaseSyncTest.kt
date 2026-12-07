package com.moneymanager.test.reimportoracle

import com.moneymanager.csvimporter.AttributeAccountMatcher
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.csvimporter.executeCsvUnimport
import com.moneymanager.csvimporter.needsCurrencyOverride
import com.moneymanager.csvimporter.planCsvUnimport
import com.moneymanager.csvimporter.withCurrency
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.importengineapi.CsvImportMutation
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importer.MatchSyncCheck
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.measureTime

/**
 * Scoped match syncs on a copy of a real database (#1712): a sample of writes (a payslip's re-import, a bank file's
 * unimport, import and re-import), each synced once with nothing but the scoped sync, timed, and once checked against a
 * whole-database sync ([MatchSyncCheck.COMPARE_WITH_WHOLE] fails the run on any difference), and a steady state that
 * changes nothing.
 *
 * It reads a person's database, so it runs only when given one, which it copies first:
 * `bazel test --config=rbe //test/app/reimportoracle:test_jvm --test_env=REAL_DB=/path/to/copy.db
 * --test_filter=RealDatabaseSyncTest --test_timeout=7200 --test_output=streamed --strategy=TestRunner=local`
 */
class RealDatabaseSyncTest {
    @Test
    fun realDatabase() {
        val path = System.getenv("REAL_DB") ?: return
        val copy = Files.createTempDirectory("real-db").resolve("real.db")
        Files.copy(File(path).toPath(), copy, StandardCopyOption.REPLACE_EXISTING)
        runTest(timeout = 2.hours) {
            val database = createTestDatabaseManager().openDatabase(DbLocation(copy.toString()))
            try {
                val timed = openDatabaseComponent(database)
                val checked = openDatabaseComponent(database, matchSyncCheck = MatchSyncCheck.COMPARE_WITH_WHOLE)

                // A fingerprint no configuration has, so the first sync matches the whole database whatever the copy last ran.
                timed.matchScopeRepository.finishMatchSync(fingerprint = "", containerAccounts = emptyMap(), whole = true)
                report("first sync (whole database)", measureTime { sync(timed) })
                report("steady state, scoped", measureTime { sync(timed) })
                report("steady state, checked", measureTime { sync(checked) })
                assertEquals(emptySet(), checked.matchScopeRepository.getPendingMatchIds(), "a sync leaves nothing pending")

                val imports =
                    timed.csvImportRepository
                        .getAllImports()
                        .first()
                        .filter { it.lastAppliedAt != null && !it.ignored }
                val payslip = imports.filter { it.lastAppliedStrategyName.orEmpty().contains("Payslip") }.maxBy { it.importTimestamp }
                val bank = imports.filter { "Payslip" !in it.lastAppliedStrategyName.orEmpty() }.maxBy { it.rowCount }
                println("REAL_DB | payslip ${payslip.originalFileName} | bank ${bank.originalFileName} (${bank.rowCount} rows)")

                for (db in listOf(timed, checked)) {
                    val label = if (db === timed) "scoped" else "checked"
                    report("re-import a payslip, $label", measureTime { reimport(db, payslip) })
                    report("re-import a bank file, $label", measureTime { reimport(db, bank) })
                    report("unimport a bank file, $label", measureTime { unimport(db, bank) })
                    report("import a bank file, $label", measureTime { import(db, bank) })
                }
                report("steady state after the writes, checked", measureTime { sync(checked) })
            } finally {
                database.close()
            }
        }
        copy.toFile().parentFile.deleteRecursively()
    }

    private suspend fun sync(db: DatabaseComponent) {
        db.importEngine.import(ImportBatch(syncMatches = true))
    }

    private suspend fun reimport(
        db: DatabaseComponent,
        file: CsvImport,
    ) {
        val result = db.reimports(skipUnchanged = false).reimportFile(file.id, force = true)
        check(result.filesFailed == 0) { "${file.originalFileName} did not re-import: $result" }
    }

    private suspend fun unimport(
        db: DatabaseComponent,
        file: CsvImport,
    ) {
        executeCsvUnimport(
            plan = planCsvUnimport(file.id, db.csvImportRepository),
            accountRepository = db.accountRepository,
            tradeRepository = db.tradeRepository,
            maintenance = db.maintenanceService,
            importEngine = db.importEngine,
            refreshViews = false,
        )
    }

    /** Imports [file] again after its unimport, with the account and currency it was last applied with. */
    private suspend fun import(
        db: DatabaseComponent,
        file: CsvImport,
    ) {
        db.importEngine.import(ImportBatch(csvImportMutations = listOf(CsvImportMutation.SetIgnored(file.id, ignored = false))))
        val staged = requireNotNull(db.csvImportRepository.getImport(file.id).first())
        val result =
            bulkApplyCsv(
                imports = listOf(staged),
                sourceAccountOverride = file.lastAppliedAccountId,
                strategies =
                    db.csvImportStrategyRepository.getAllStrategies().first().map { strategy ->
                        if (strategy.needsCurrencyOverride()) strategy.withCurrency(file.lastAppliedCurrencyId) else strategy
                    },
                currencies = db.currencyRepository.getAllCurrencies().first(),
                accountMappingRepository = db.accountMappingRepository,
                accountRepository = db.accountRepository,
                csvImportRepository = db.csvImportRepository,
                maintenance = db.maintenanceService,
                importEngine = db.importEngine,
                onProgress = {},
                passThroughAccounts = db.passThroughAccountRepository.getAll().first(),
                cryptoRepository = db.cryptoRepository,
                attributeAccountMatchers = AttributeAccountMatcher.registry(db.accountAttributeRepository.getAll().first()),
                tradeRepository = db.tradeRepository,
                refreshViews = false,
            )
        check(result.filesFailed == 0) { "${file.originalFileName} did not import: ${result.files}" }
    }

    private fun report(
        step: String,
        time: Duration,
    ) = println("REAL_DB | $step | ${time.inWholeMilliseconds} ms")
}
