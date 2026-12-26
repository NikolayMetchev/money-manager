package com.moneymanager.test.comparison

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.core.db.integrityProblems
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.ImportRequest
import com.moneymanager.core.engine.applyRequest
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.test.core.db.onTestDevice
import com.moneymanager.test.reimportoracle.OracleCorpus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TransferSliceTest {
    @Test
    fun `the Monzo and Marcus transfer has the same legs and evidence in every import order`() =
        runTest {
            val files = assertNotNull(OracleCorpus.MONZO_MARCUS.gift().readFiles())
            val [monzo, marcus] = files
            val routes = listOf(listOf(files), listOf(listOf(monzo), listOf(marcus)), listOf(listOf(marcus), listOf(monzo)))
            for (route in routes) {
                withInMemoryLedger { database ->
                    for (batch in route) assertTrue(database.applyRequest(ImportRequest(batch, FILE_TIME.onTestDevice())).changed)
                    val queries = database.ledgerQueries
                    for (file in files) {
                        val source = database.filesQueries.fileByChecksum(file.batch.source.value).awaitAsOne()
                        assertContentEquals(file.original, database.filesQueries.originalFile(source).awaitAsOne())
                    }
                    val mark = queries.mark().awaitAsOne()
                    val changes = queries.changes().awaitAsList()
                    for (batch in route) assertFalse(database.applyRequest(ImportRequest(batch, FILE_TIME.onTestDevice())).changed)
                    assertEquals(mark, queries.mark().awaitAsOne())
                    assertEquals(changes, queries.changes().awaitAsList())
                    val matches = queries.matchedRecords().awaitAsList()
                    assertEquals(2, matches.size)
                    assertEquals(1, matches.map { it.transaction_id }.distinct().size)

                    val pages = LedgerPages(database)
                    assertEquals(
                        mapOf("Account 40005678" to "-25", "Marcus" to "25"),
                        pages.accounts().associate { it.account to it.amount.plain() },
                    )
                    val transaction = pages.transactions("Marcus").single()
                    assertEquals(setOf("To Marcus", "Transfer from 40005678"), transaction.descriptions.toSet())
                    val details = DetailQueries(database)
                    val legs = assertNotNull(details.transaction(transaction.id)).legs.map { it.leg }
                    assertEquals(
                        listOf("Account 40005678" to "-25", "Marcus" to "25"),
                        legs.map { it.account.name to it.amount.toString() },
                    )
                    assertEquals(setOf("GBP"), legs.map { it.asset.symbol }.toSet())
                    for (leg in legs) {
                        val evidence = details.evidence(leg.id)
                        assertEquals(setOf("OWN", "CLAIMED"), evidence.map { it.standing }.toSet())
                        assertEquals(
                            mapOf(monzo.fileName to (7L to "-25.00"), marcus.fileName to (2L to "25.00")),
                            evidence.associate { line ->
                                val row = line.rows.single()
                                assertEquals(1L, row.row)
                                val cell = row.cells.single { it.marked }
                                line.source.name to (cell.column to cell.value)
                            },
                        )
                    }
                    assertTrue(database.integrityProblems().isEmpty())
                }
            }
        }
}
