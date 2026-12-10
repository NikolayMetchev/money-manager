package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.bulkApplyCsv
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.importengineapi.createAccount
import com.moneymanager.importengineapi.createCsvImport
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.installBuiltInCsvStrategies
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration

/**
 * Wise's transaction history and its balance statement record the same payments under different columns. Importing
 * both, in either order, books each payment once.
 */
class WiseExportsE2ETest : DbTest() {
    private val maintenance =
        object : Maintenance {
            override suspend fun reindex(): Duration = Duration.ZERO

            override suspend fun vacuum(): Duration = Duration.ZERO

            override suspend fun analyze(): Duration = Duration.ZERO

            override suspend fun refreshMaterializedViews(): Duration = Duration.ZERO

            override suspend fun fullRefreshMaterializedViews(): Duration = Duration.ZERO
        }

    private val historyColumns =
        (
            "ID,Status,Direction,Created on,Finished on,Source fee amount,Source fee currency,Target fee amount," +
                "Target fee currency,Source name,Source amount (after fees),Source currency,Target name," +
                "Target amount (after fees),Target currency,Exchange rate,Reference,Batch,Created by,Category,Note"
        ).split(",")

    private val statementColumns =
        (
            "TransferWise ID,Date,Date Time,Amount,Currency,Description,Payment Reference,Running Balance,Exchange From," +
                "Exchange To,Exchange Rate,Payer Name,Payee Name,Payee Account Number,Merchant,Card Last Four Digits," +
                "Card Holder Full Name,Attachment,Note,Total fees,Exchange To Amount,Transaction Type,Transaction Details Type"
        ).split(",")

    private fun historyRow(
        id: String,
        time: String,
        amount: String,
        fee: String,
        target: String,
        total: String,
        reference: String = "",
    ) = listOf(
        id,
        "COMPLETED",
        "OUT",
        time,
        time,
        fee,
        "EUR",
        "",
        "",
        "Holder",
        amount,
        "EUR",
        target,
        total,
        "EUR",
        "1.0",
        reference,
        "",
        "Holder",
        "General",
        "",
    )

    private fun statementRow(
        id: String,
        time: String,
        amount: String,
        balance: String,
        merchant: String,
        type: String,
        description: String = "Card transaction at $merchant",
    ) = listOf(
        id,
        time.substringBefore(" "),
        time,
        amount,
        "EUR",
        description,
        "",
        balance,
        "",
        "",
        "",
        "",
        "",
        "",
        merchant,
        "",
        "",
        "",
        "",
        "0",
        "",
        "DEBIT",
        type,
    )

    // 22.10 on a card, a 100.00 cash withdrawal with 5.95 of fees, and the monthly service fee.
    private val historyRows =
        listOf(
            historyRow("CARD_TRANSACTION-3695047474", "2026-04-20 11:39:52", "22.10", "0.00", "Avolta - Tenerife", "22.10"),
            historyRow("CARD_TRANSACTION-3657285501", "2026-04-10 16:47:18", "100.00", "5.95", "Av De Las Americas", "105.95"),
            historyRow(
                "ACCRUAL_CHARGE-16382514",
                "2026-04-02 14:38:30",
                "0.28",
                "",
                "TransferWise",
                "0.28",
                reference = "Assets fee 16382514",
            ),
        )

    private val statementRows =
        listOf(
            statementRow("CARD-3695047474", "20-04-2026 12:39:52.429", "-22.1", "431.74", "Avolta Tenerife Sur", "CARD"),
            statementRow("CARD-3657285501", "10-04-2026 17:47:19", "-105.95", "1907.06", "Av De Las Americas Arona", "CARD"),
            statementRow(
                "ACCRUAL_CHECKOUT-invoice-26208974",
                "02-04-2026 15:38:30",
                "-0.28",
                "2013.01",
                "",
                "ACCRUAL_CHARGE",
                description = "EUR Assets service fee",
            ),
        )

    private suspend fun import(
        name: String,
        columns: List<String>,
        rows: List<List<String>>,
    ) {
        val id =
            repositories.importEngine.createCsvImport(
                fileName = name,
                headers = columns,
                rows = rows,
                fileChecksum = "$name-checksum",
                fileLastModified = Clock.System.now(),
            )
        val file: CsvImport = repositories.csvImportRepository.getImport(id).first()!!
        val result =
            bulkApplyCsv(
                imports = listOf(file),
                sourceAccountOverride = null,
                strategies = repositories.csvImportStrategyRepository.getAllStrategies().first(),
                currencies = repositories.currencyRepository.getAllCurrencies().first(),
                accountMappingRepository = repositories.accountMappingRepository,
                accountRepository = repositories.accountRepository,
                csvImportRepository = repositories.csvImportRepository,
                maintenance = maintenance,
                importEngine = repositories.importEngine,
                onProgress = { },
            )
        assertEquals(1, result.filesImported, "$name: ${result.files}")
        imported += id
    }

    private val imported = mutableListOf<CsvImportId>()

    private suspend fun reimportEachAndAssertSpentOnce() {
        imported.toList().forEach { id ->
            repositories.reimports().reimportFile(id, force = true)
            assertSpentOnce()
        }
    }

    private suspend fun history() = import("transaction-history.csv", historyColumns, historyRows)

    private suspend fun statement() = import("statement_1_EUR.csv", statementColumns, statementRows)

    /** What the Wise account is down by, and each counted movement out of it, for the failure message. */
    private suspend fun assertSpentOnce() {
        val accounts = repositories.accountRepository.getAllAccounts().first()
        val names = accounts.associate { it.id to it.name }
        val wise = accounts.single { it.name == "Wise" }.id
        val counted: List<Transfer> =
            repositories.transactionRepository
                .getTransactionsByAccount(wise)
                .first()
                .filterNot { transfer -> transfer.attributes.any { it.attributeType.name == "excluded" } }
        val spent =
            counted
                .filter { it.sourceAccountId == wise }
                .fold(BigDecimal("0")) { total, transfer -> total + transfer.amount.toDisplayValue() }
        val described = counted.joinToString("\n") { "${it.timestamp} ${it.amount.toDisplayValue()} -> ${names[it.targetAccountId]}" }
        assertEquals(0, spent.compareTo(BigDecimal("128.33")), "spent $spent:\n$described")
    }

    @Test
    fun historyAloneSpendsTheTotal() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()
            history()
            assertSpentOnce()
        }

    @Test
    fun statementAloneSpendsTheTotal() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()
            statement()
            assertSpentOnce()
        }

    @Test
    fun historyThenStatementBooksEachPaymentOnce() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()
            history()
            statement()
            assertSpentOnce()
            reimportEachAndAssertSpentOnce()
        }

    @Test
    fun statementThenHistoryBooksEachPaymentOnce() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()
            statement()
            history()
            assertSpentOnce()
            reimportEachAndAssertSpentOnce()
        }

    @Test
    fun `a row in two history files is recorded by both and either leads to the other`() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()
            import("transaction-history.csv", historyColumns, historyRows)
            import("transaction-history 2024.csv", historyColumns, historyRows)
            val [first, second] = imported
            val payment =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.name == "Avolta - Tenerife" }
            val transfer =
                repositories.transactionRepository
                    .getTransactionsByAccount(payment.id)
                    .first()
                    .single()
            val rows = repositories.transferSourceRepository.getFileRowsRecording(transfer.id)
            assertEquals(listOf(first, second), rows.map { it.importId })
            assertEquals(1, rows.map { it.rowIndex }.distinct().size, rows.toString())
        }

    private fun paidTo(
        iban: String,
        row: List<String>,
    ) = row.toMutableList().also { it[statementColumns.indexOf("Payee Account Number")] = iban }

    @Test
    fun `an unknown payee account number creates an account that keeps it through a merge`() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()
            val iban = "NL41CCBV1000512215"
            import("statement_1_EUR.csv", statementColumns, listOf(paidTo(iban, statementRows[0])))
            val created =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .single { it.name == "Avolta Tenerife Sur" }
            val monzo =
                repositories.importEngine
                    .createAccount(Account(id = AccountId(0), name = "Monzo EUR", openingDate = Clock.System.now()), Source.Manual)

            repositories.accountRepository.mergeAccounts(deletedAccount = created.id, survivingAccount = monzo)
            val held = repositories.accountAttributeRepository.getByAccount(monzo).first()
            assertEquals(listOf(iban), held.filter { it.attributeType.name == "account-external-id" }.map { it.value })

            val later = statementRows[1].toMutableList().also { it[statementColumns.indexOf("Merchant")] = "A Different Name" }
            import("statement_2_EUR.csv", statementColumns, listOf(paidTo(iban, later)))
            val names =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .map { it.name }
            assertEquals(false, "A Different Name" in names, names.toString())
            val toMonzo = repositories.transactionRepository.getTransactionsByAccount(monzo).first()
            assertEquals(2, toMonzo.size)
        }

    @Test
    fun `payees whose account numbers share a group each get an account holding theirs`() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()
            import(
                "statement_1_EUR.csv",
                statementColumns,
                listOf(paidTo("NL41 CCBV 1000 5122 15", statementRows[0]), paidTo("BG77 UBBS 8888 1000 3716 51", statementRows[1])),
            )
            val held =
                repositories.accountAttributeRepository
                    .getAll()
                    .first()
                    .filter { it.attributeType.name == "account-external-id" }
                    .map { it.value }
                    .toSet()
            assertEquals(setOf("NL41CCBV1000512215", "BG77UBBS88881000371651"), held)
        }

    @Test
    fun `a payee named first without an account number and then with one is one account holding it`() =
        runDbTest {
            repositories.installBuiltInCsvStrategies()

            fun toAlex(row: List<String>) = row.toMutableList().also { it[statementColumns.indexOf("Merchant")] = "Alex" }
            import(
                "statement_1_EUR.csv",
                statementColumns,
                listOf(toAlex(statementRows[0]), paidTo("GB11 ABCD 1234", toAlex(statementRows[1]))),
            )
            val accounts = repositories.accountRepository.getAllAccounts().first()
            val alex = accounts.single { it.name == "Alex" }.id
            val held = repositories.accountAttributeRepository.getByAccount(alex).first()
            assertEquals(listOf("GB11ABCD1234"), held.filter { it.attributeType.name == "account-external-id" }.map { it.value })
            assertEquals(
                2,
                repositories.transactionRepository
                    .getTransactionsByAccount(alex)
                    .first()
                    .size,
                accounts.map { it.name }.toString(),
            )
        }
}
