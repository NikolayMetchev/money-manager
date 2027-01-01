package com.moneymanager.csvimporter

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.openGaps
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/** Binance's transaction history export, through the built-in Binance CSV strategy. */
class BinanceTest {
    @Test
    fun `a Dual Savings settlement waits for what went in for it`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement())
                assertEquals(
                    mapOf(
                        "Binance BTC" to "-0.5",
                        "Binance Dual Savings BTC" to "0.5",
                        "Binance BUSD" to "9000",
                        "Unidentified BUSD" to "-9000",
                    ),
                    database.balances(),
                )
                assertEquals(listOf(GAP), database.openGaps().map { it.name })
            }
        }

    @Test
    fun `naming the coin that went in exchanges it for what the settlement paid`() =
        runTest {
            withInMemoryLedger { database ->
                database.import(statement())
                val gap = database.openGaps().single()
                val dualSavings = database.id("ACCOUNT", "Binance Dual Savings")
                val bitcoin = database.id("ASSET", "BTC")
                val answer =
                    RequestDecision.AnswerGap(
                        gap.record,
                        GAP,
                        listOf(AnswerLine(AnswerAccount.Known(dualSavings), bitcoin, BigDecimal("-0.5"))),
                    )
                val result = database.applyRequest(ImportRequest(time = AT.onTestDevice(), decisions = listOf(answer)))
                assertEquals(RequestStatus.SAVED, result.status, "$result")
                assertEquals(mapOf("Binance BTC" to "-0.5", "Binance BUSD" to "9000"), database.balances())
                assertEquals(emptyList(), database.openGaps())
            }
        }

    private suspend fun LedgerDatabase.id(
        kind: String,
        name: String,
    ): Long =
        read.entitiesQueries
            .entitiesOfKind(kind)
            .awaitAsList()
            .single { it.name == name }
            .id

    private suspend fun LedgerDatabase.import(file: FileBatch) {
        val result = applyRequest(ImportRequest(listOf(file), AT.onTestDevice()))
        assertEquals(RequestStatus.SAVED, result.status, "$result")
    }

    private suspend fun LedgerDatabase.balances(): Map<String, String> =
        testReads.ledgerReadsQueries
            .allCountedLegs()
            .awaitAsList()
            .groupBy { "${it.account} ${it.asset}" }
            .mapValues { [_, legs] -> legs.sumOf { it.amount.toBigDecimal() }.stripTrailingZeros().toPlainString() }
            .filterValues { it != "0" }

    private suspend fun statement(): FileBatch {
        val csv =
            listOf(
                "User_ID,UTC_Time,Account,Operation,Coin,Change,Remark",
                "1,2020-05-01 10:00:00,Spot,Dual Savings Purchase,BTC,-0.5,",
                "1,2020-06-01 10:00:00,Spot,Dual Savings Settlement,BUSD,9000,",
            ).joinToString("\n")
        return assertIs<FileReading.Read>(readFile(SourceFile("binance.csv", csv.encodeToByteArray()), AT)).file
    }

    private companion object {
        val AT: Instant = Instant.parse("2026-12-19T00:00:00Z")
        const val GAP = "What went into Dual Savings for it"
    }
}
