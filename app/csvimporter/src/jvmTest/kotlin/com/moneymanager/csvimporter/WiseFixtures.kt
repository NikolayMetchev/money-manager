package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importer.addEntityFacts
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createEntity
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/** What the Wise tests share: the two exports' columns, rows made from a few values, and the ledger read back. */
internal object WiseFixtures {
    val AT: Instant = Instant.parse("2026-12-19T00:00:00Z")

    val HISTORY_COLUMNS =
        listOf(
            "ID",
            "Status",
            "Direction",
            "Created on",
            "Finished on",
            "Source fee amount",
            "Source fee currency",
            "Target fee amount",
            "Target fee currency",
            "Source name",
            "Source amount (after fees)",
            "Source currency",
            "Target name",
            "Target amount (after fees)",
            "Target currency",
            "Exchange rate",
            "Reference",
            "Batch",
            "Created by",
            "Category",
            "Note",
        )

    val STATEMENT_COLUMNS =
        listOf(
            "TransferWise ID",
            "Date",
            "Date Time",
            "Amount",
            "Currency",
            "Description",
            "Payment Reference",
            "Running Balance",
            "Exchange From",
            "Exchange To",
            "Exchange Rate",
            "Payer Name",
            "Payee Name",
            "Payee Account Number",
            "Merchant",
            "Card Last Four Digits",
            "Card Holder Full Name",
            "Attachment",
            "Note",
            "Total fees",
            "Exchange To Amount",
            "Transaction Type",
            "Transaction Details Type",
        )

    /** A history row: by default a 22.10 EUR card payment out of Wise. */
    @Suppress("LongParameterList")
    fun historyRow(
        id: String = "TRANSFER-1",
        status: String = "COMPLETED",
        direction: String = "OUT",
        createdOn: String = "2026-04-20 11:39:52",
        sourceName: String = "Alex Smith",
        sourceAmount: String = "22.10",
        sourceFee: String = "0.00",
        sourceCurrency: String = "EUR",
        targetName: String = "Harbour Cafe",
        targetAmount: String = "22.10",
        targetCurrency: String = "EUR",
        exchangeRate: String = "1.0",
        reference: String = "",
    ): List<String> =
        listOf(
            id,
            status,
            direction,
            createdOn,
            createdOn,
            sourceFee,
            sourceCurrency,
            "",
            "",
            sourceName,
            sourceAmount,
            sourceCurrency,
            targetName,
            targetAmount,
            targetCurrency,
            exchangeRate,
            reference,
            "",
            "Alex Smith",
            "General",
            "",
        )

    /** A statement row: by default a 22.10 EUR payment out of Wise. */
    fun statementRow(vararg values: Pair<String, String>): List<String> {
        val byName =
            mapOf(
                "TransferWise ID" to "TRANSFER-1",
                "Date Time" to "10-04-2026 17:47:19",
                "Amount" to "-22.1",
                "Currency" to "EUR",
                "Description" to "Description",
                "Running Balance" to "431.74",
                "Transaction Details Type" to "TRANSFER",
            ) + values
        return STATEMENT_COLUMNS.map { byName[it].orEmpty() }
    }

    suspend fun history(
        rows: List<List<String>>,
        name: String = "transaction-history.csv",
        producedAt: Instant = AT,
    ): FileBatch = read(name, HISTORY_COLUMNS, rows, producedAt)

    suspend fun statement(
        rows: List<List<String>>,
        name: String = "statement_1_EUR.csv",
        producedAt: Instant = AT,
    ): FileBatch = read(name, STATEMENT_COLUMNS, rows, producedAt)

    private suspend fun read(
        name: String,
        columns: List<String>,
        rows: List<List<String>>,
        producedAt: Instant,
    ): FileBatch {
        val csv = (listOf(columns) + rows).joinToString("\n") { row -> row.joinToString(",") { quoted(it) } }
        return assertIs<FileReading.Read>(readFile(SourceFile(name, csv.encodeToByteArray()), producedAt)).file
    }

    private fun quoted(value: String) = if (',' in value) "\"$value\"" else value

    suspend fun LedgerDatabase.import(file: FileBatch) {
        val result = applyRequest(ImportRequest(listOf(file), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    /** Every counted balance that isn't zero, by account and asset: `"Wise EUR"`. */
    suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    suspend fun LedgerDatabase.accounts(): List<String> =
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .map { it.name }

    suspend fun LedgerDatabase.account(name: String): Long =
        read.entitiesQueries
            .entitiesOfKind("ACCOUNT")
            .awaitAsList()
            .single { it.name == name }
            .id

    /** The descriptions of the Wise account's transactions, newest first. */
    suspend fun LedgerDatabase.descriptions(): List<String> =
        testReads.ledgerReadsQueries
            .transactionsForAccount("Wise")
            .awaitAsList()
            .map { it.description }

    suspend fun LedgerDatabase.identifiers(account: Long): List<String> =
        read.entitiesQueries
            .identifiersOf(account)
            .awaitAsList()
            .map { it.identifier_value }

    /** An account a person made, holding [iban]. */
    suspend fun LedgerDatabase.accountHolding(
        name: String,
        iban: String,
    ): Long =
        createEntity(EntityKind.ACCOUNT, name, AT.onTestDevice()).also {
            addEntityFacts(it, listOf(TypedFact.AccountId(AccountIdentifier.Iban(iban))), AT.onTestDevice())
        }

    /** Well-known example IBANs, which belong to nobody. */
    const val IBAN = "NL91ABNA0417164300"
    const val OTHER_IBAN = "DE89370400440532013000"
}
