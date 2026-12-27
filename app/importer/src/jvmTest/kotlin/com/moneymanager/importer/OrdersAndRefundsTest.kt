package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.purchaseOf
import com.moneymanager.database.refundsOf
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.OrderMeasure
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.OrderQuantity
import com.moneymanager.domain.model.OrderRecord
import com.moneymanager.domain.model.OrderSide
import com.moneymanager.domain.model.OrderState
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SourceChange
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class OrdersAndRefundsTest {
    @Test
    fun `fills that add up in both assets are one trade with the sum`() =
        ledger { database ->
            val fills = trades("api", Fill("-1990", "1"), Fill("-2000", "1"), Fill("-2000.004", "1.0000001"))
            database.applyRequest(ImportRequest(listOf(fills, trades("csv", Fill("-5990", "3"))), TIME)).requireSaved()
            assertEquals(1, database.transactionCount())
            assertEquals(mapOf("ETH" to BigDecimal("3.0000001"), "GBP" to BigDecimal("-5990.004")), database.balances())

            val removed = ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey("csv") to SourceChange.REMOVE))
            database.applyRequest(removed).requireSaved()
            assertEquals(3, database.transactionCount())
        }

    @Test
    fun `fills that add up in one asset alone stay apart`() =
        ledger { database ->
            val fills = trades("api", Fill("-1990", "1.2"), Fill("-2000", "1.3"))
            database.applyRequest(ImportRequest(listOf(fills, trades("csv", Fill("-3990", "2.4"))), TIME)).requireSaved()
            assertEquals(3, database.transactionCount())
        }

    @Test
    fun `any number of fills join a trade of the same order`() =
        ledger { database ->
            val six = List(6) { Fill("-1000", "0.5") }.toTypedArray()
            val order = OrderNumber("Binance order", "8841")
            database
                .applyRequest(
                    ImportRequest(listOf(trades("api", *six, order = order), trades("csv", Fill("-6000", "3"), order = order)), TIME),
                ).requireSaved()
            assertEquals(1, database.transactionCount())
            val id =
                database.read.ordersQueries
                    .orderByNumber("Binance order", "8841")
                    .awaitAsOne()
            assertEquals(
                7,
                database.read.ordersQueries
                    .fillsForOrder(id)
                    .awaitAsList()
                    .size,
            )
            assertEquals(
                1,
                database.read.ordersQueries
                    .orderTransactions(id)
                    .awaitAsList()
                    .size,
            )
        }

    @Test
    fun `without an order more than four fills stay apart`() =
        ledger { database ->
            val six = List(6) { Fill("-1000", "0.5") }.toTypedArray()
            database.applyRequest(ImportRequest(listOf(trades("api", *six), trades("csv", Fill("-6000", "3"))), TIME)).requireSaved()
            assertEquals(7, database.transactionCount())
        }

    @Test
    fun `an order is what its newest record says and goes when nothing mentions it`() =
        ledger { database ->
            val number = OrderNumber("Binance order", "8841")
            val open = order(number, OrderState.OPEN)
            database.applyRequest(ImportRequest(listOf(trades("orders 3 May", orders = listOf(open))), TIME)).requireSaved()
            val id =
                database.read.ordersQueries
                    .orderByNumber("Binance order", "8841")
                    .awaitAsOne()
            assertEquals(
                "OPEN",
                database.read.ordersQueries
                    .currentOrder(id)
                    .awaitAsOne()
                    .state,
            )

            val filled = trades("orders 5 May", orders = listOf(open.copy(state = OrderState.FILLED)), producedAt = LATER)
            database.applyRequest(ImportRequest(listOf(filled), TIME)).requireSaved()
            val current =
                database.read.ordersQueries
                    .currentOrder(id)
                    .awaitAsOne()
            assertEquals("FILLED", current.state)
            assertEquals("3000000000000000000", current.amount)
            assertEquals("2000000000000000000000", current.price)
            assertEquals(
                2,
                database.read.ordersQueries
                    .recordsForOrder(id)
                    .awaitAsList()
                    .size,
            )
            assertEquals(0L, database.transactionCount().toLong())

            for (source in listOf("orders 3 May", "orders 5 May")) {
                database
                    .applyRequest(ImportRequest(time = TIME, sourceChanges = mapOf(SourceKey(source) to SourceChange.ERASE)))
                    .requireSaved()
            }
            assertNull(
                database.read.ordersQueries
                    .orderByNumber("Binance order", "8841")
                    .awaitAsOneOrNull(),
            )
        }

    @Test
    fun `an order keeps its side and what its quantity is measured in whatever its state`() =
        ledger { database ->
            val states = listOf(OrderState.PARTLY_FILLED, OrderState.CANCELLED, OrderState.REJECTED)
            val orders =
                states.mapIndexed { index, state ->
                    order(OrderNumber("Binance order", "90$index"), state).copy(
                        side = OrderSide.SELL,
                        quantity = OrderQuantity(OrderMeasure.AGAINST, BigDecimal("6000")),
                    )
                }
            database.applyRequest(ImportRequest(listOf(trades("orders", orders = orders)), TIME)).requireSaved()
            for ([index, state] in states.withIndex()) {
                val id =
                    database.read.ordersQueries
                        .orderByNumber("Binance order", "90$index")
                        .awaitAsOne()
                val current =
                    database.read.ordersQueries
                        .currentOrder(id)
                        .awaitAsOne()
                assertEquals(listOf(state.name, "SELL", "AGAINST"), listOf(current.state, current.side, current.measured_in))
            }
        }

    @Test
    fun `only a trade fills an order and an order is reported once`() =
        ledger { database ->
            val number = OrderNumber("Binance order", "8841")
            val transfer = file("Current", "Shop", "-10")
            val record =
                transfer.batch.records
                    .single()
                    .copy(fillOf = number)
            val filling = FileBatch(transfer.fileName, transfer.rows, transfer.batch.copy(records = listOf(record)), transfer.original)
            assertEquals(listOf("Only a trade fills an order"), database.applyRequest(ImportRequest(listOf(filling), TIME)).problems)
            val twice = trades("orders", orders = listOf(order(number, OrderState.OPEN), order(number, OrderState.FILLED)))
            assertEquals(listOf("An order is reported twice"), database.applyRequest(ImportRequest(listOf(twice), TIME)).problems)
        }

    @Test
    fun `a refund names its purchase and a person has the last word`() =
        ledger { database ->
            val refund = refundFile(TransactionIdentifier("Receipt", "R-1"))
            database.applyRequest(ImportRequest(listOf(refund), TIME)).requireSaved()
            val refundTransaction = database.transactionOf("Refund.csv")
            assertEquals(
                emptyList(),
                database.read.categoriesQueries
                    .purchaseTransaction(refundTransaction)
                    .awaitAsList(),
            )

            // The link waits for the purchase, and works as soon as its file is added.
            val purchase = purchaseFile()
            database.applyRequest(ImportRequest(listOf(purchase), TIME)).requireSaved()
            val purchaseTransaction = database.transactionOf("Shop.csv")
            assertEquals(
                purchaseTransaction,
                database.read.categoriesQueries
                    .purchaseTransaction(refundTransaction)
                    .awaitAsList()
                    .single()
                    .purchase_id,
            )
            assertEquals(purchaseTransaction, database.purchaseOf(refundTransaction))
            assertEquals(listOf(refundTransaction), database.refundsOf(purchaseTransaction))
            assertEquals(mapOf("GBP" to BigDecimal.ZERO), database.balances())

            val refundRecord = database.recordOf("Refund.csv")
            val purchaseRecord = database.recordOf("Shop.csv")
            val notRefund = RequestDecision.Refund(refundRecord, purchaseRecord, refunds = false)
            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(notRefund))).requireSaved()
            assertEquals(
                emptyList(),
                database.read.categoriesQueries
                    .purchaseTransaction(refundTransaction)
                    .awaitAsList(),
            )
            assertNull(database.purchaseForRefund(refundRecord))
            assertEquals(emptyList(), database.refundsOf(purchaseTransaction))

            database.applyRequest(ImportRequest(time = TIME, decisions = listOf(notRefund.copy(refunds = true)))).requireSaved()
            assertEquals(
                purchaseTransaction,
                database.read.categoriesQueries
                    .purchaseTransaction(refundTransaction)
                    .awaitAsList()
                    .single()
                    .purchase_id,
            )
            assertEquals(purchaseRecord, database.purchaseForRefund(refundRecord))
            assertEquals(listOf(refundTransaction), database.refundsOf(purchaseTransaction))
        }

    private class Fill(
        val gbp: String,
        val eth: String,
    )

    private fun trades(
        source: String,
        vararg fills: Fill,
        order: OrderNumber? = null,
        orders: List<OrderRecord> = emptyList(),
        producedAt: Instant = TIME.time,
    ): FileBatch {
        val rows = fills.indices.associate { SourceRow(0, it + 1) to listOf(fills[it].gbp, fills[it].eth) }
        val records =
            fills.mapIndexed { index, fill ->
                val row = SourceRow(0, index + 1)
                ImportRecord(
                    EventTime.Exact(Instant.parse("2026-12-07T10:00:0${index}Z")),
                    "Bought ETH",
                    lines =
                        listOf(
                            exchangeLine(Standing.Own, "GBP", fill.gbp, row, 0),
                            exchangeLine(Standing.Own, "ETH", fill.eth, row, 1),
                        ),
                    fillOf = order,
                )
            }
        val batch =
            ImportBatch(
                SourceKey(source),
                producedAt = producedAt,
                reading = Reading("Binance $source", institution = "Binance"),
                records = records,
                orders = orders,
            )
        return FileBatch("$source.csv", rows, batch, source.encodeToByteArray())
    }

    private fun exchangeLine(
        standing: Standing,
        asset: String,
        amount: String,
        row: SourceRow,
        column: Int,
    ) = ImportLine(
        standing,
        LineAccount.Reported(binance),
        currency(asset),
        BigDecimal(amount),
        setOf(row),
        listOf(Place.Cell(0, row.row, column)),
        exchanged = true,
    )

    private fun order(
        number: OrderNumber,
        state: OrderState,
    ) = OrderRecord(
        number,
        binance,
        Instant.parse("2026-05-03T09:00:00Z"),
        OrderSide.BUY,
        currency("ETH"),
        currency("GBP"),
        state,
        OrderQuantity(OrderMeasure.ASSET, BigDecimal("3")),
        BigDecimal("2000"),
        mapOf("Good until" to "cancelled"),
    )

    private fun refundFile(purchase: TransactionIdentifier): FileBatch {
        val base = file("Current", "Shop", "4")
        val record =
            base.batch.records
                .single()
                .copy(description = "Refund", refundOf = setOf(purchase))
        return FileBatch(
            "Refund.csv",
            base.rows,
            base.batch.copy(source = SourceKey("Refund"), records = listOf(record)),
            "refund".encodeToByteArray(),
        )
    }

    private fun purchaseFile(): FileBatch {
        val base = file("Current", "Shop", "-4")
        val record =
            base.batch.records
                .single()
                .copy(identifiers = setOf(TransactionIdentifier("Receipt", "R-1")))
        return FileBatch(
            "Shop.csv",
            base.rows,
            base.batch.copy(source = SourceKey("Shop"), records = listOf(record)),
            "shop".encodeToByteArray(),
        )
    }

    private fun ledger(test: suspend (LedgerDatabase) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                test(database)
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun LedgerDatabase.transactionCount(): Int =
        this.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()
            .size

    private suspend fun LedgerDatabase.recordOf(file: String): Long =
        this.read.reportQueries
            .reportRecords()
            .awaitAsList()
            .single { record ->
                read.reportQueries
                    .reportSources()
                    .awaitAsList()
                    .single { it.source_id == record.source_id }
                    .name == file
            }.id

    private suspend fun LedgerDatabase.transactionOf(file: String): Long {
        val record = recordOf(file)
        return read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .single { it.record_id == record }
            .transaction_id
    }

    private suspend fun LedgerDatabase.balances(): Map<String, BigDecimal> =
        read.ledgerQueries
            .allLegs()
            .awaitAsList()
            .filter { it.account == "Binance" || it.account == "Current" }
            .groupBy({ it.asset }, { BigDecimal(it.amount) })
            .mapValues { [_, amounts] -> amounts.fold(BigDecimal.ZERO) { sum, amount -> sum + amount } }

    private companion object {
        val LATER: Instant = Instant.parse("2026-12-10T00:00:00Z")
        val binance = AccountRecord(listOf(Fact("Binance")), emptyList())

        fun currency(code: String) = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(code))))
    }
}
