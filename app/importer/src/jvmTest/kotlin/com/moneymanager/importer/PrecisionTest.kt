package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.withInMemoryLedger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.Gap
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.OrderMeasure
import com.moneymanager.domain.model.OrderNumber
import com.moneymanager.domain.model.OrderQuantity
import com.moneymanager.domain.model.OrderRecord
import com.moneymanager.domain.model.OrderSide
import com.moneymanager.domain.model.OrderState
import com.moneymanager.domain.model.Standing
import com.moneymanager.domain.model.StatedFigure
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.AnswerLine
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.test.database.read.testReads
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrecisionTest {
    @Test
    fun `a line of more than 18 decimals is refused`() =
        ledger { database ->
            assertEquals(TOO_PRECISE, database.applyRequest(ImportRequest(listOf(file("Current", "Shop", FINER)), TIME)).problems)
            assertTrue(
                database.testReads.ledgerReadsQueries
                    .allLegs()
                    .awaitAsList()
                    .isEmpty(),
            )
        }

    @Test
    fun `zeros after the 18th decimal are not extra precision`() =
        ledger { database ->
            database.applyRequest(ImportRequest(listOf(file("Current", "Shop", FINEST + "000")), TIME)).requireSaved()
            assertEquals(
                setOf(FINEST, FINEST.removePrefix("-")),
                database.testReads.ledgerReadsQueries
                    .allLegs()
                    .awaitAsList()
                    .map { it.amount }
                    .toSet(),
            )
        }

    @Test
    fun `a stated balance of more than 18 decimals is refused`() =
        ledger { database ->
            val base = file("Current", "Shop", "-10")
            val record = base.batch.records.single()
            val balance = record.lines.first().copy(standing = Standing.Stated(StatedFigure.Balance()), amount = BigDecimal(FINER))
            val stated = base.with(base.batch.copy(records = listOf(record.copy(lines = record.lines + balance))))
            assertEquals(TOO_PRECISE, database.applyRequest(ImportRequest(listOf(stated), TIME)).problems)
        }

    @Test
    fun `an order for an amount or at a price of more than 18 decimals is refused`() =
        ledger { database ->
            val finer = BigDecimal(FINER.removePrefix("-"))
            val order =
                OrderRecord(
                    OrderNumber("Binance order", "1"),
                    AccountRecord(listOf(Fact("Binance")), emptyList()),
                    TIME.time,
                    OrderSide.BUY,
                    currency("ETH"),
                    currency("GBP"),
                    OrderState.OPEN,
                )
            val base = file("Current", "Shop", "-10")
            for (refused in listOf(order.copy(quantity = OrderQuantity(OrderMeasure.ASSET, finer)), order.copy(limit = finer))) {
                val orders = base.with(base.batch.copy(orders = listOf(refused)))
                assertEquals(TOO_PRECISE, database.applyRequest(ImportRequest(listOf(orders), TIME)).problems)
            }
        }

    @Test
    fun `an amount a person types with more than 18 decimals is refused`() =
        ledger { database ->
            val base = file("Current", "Shop", "-10")
            val record = base.batch.records.single()
            val gap = base.with(base.batch.copy(records = listOf(record.copy(gaps = listOf(Gap("Fee", GapKind.EVENT))))))
            database.applyRequest(ImportRequest(listOf(gap), TIME)).requireSaved()
            val matched =
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .single()
            val saved = matched.record_id
            val line =
                database.read.ledgerQueries
                    .recordLines(saved)
                    .awaitAsList()
                    .first()
            val gbp =
                checkNotNull(
                    database.read.ledgerQueries
                        .transactionLegsWithAccounts(matched.transaction_id)
                        .awaitAsList()
                        .first()
                        .asset_id,
                )
            val account =
                database.testReads.entityReadsQueries
                    .findEntityNames("ACCOUNT", "current")
                    .awaitAsOne()
            val finer = BigDecimal(FINER)
            for (typed in listOf(
                RequestDecision.CorrectAmounts(mapOf(line.id to finer)),
                RequestDecision.TypeWorth(account, gbp, finer, TIME.time),
                RequestDecision.AnswerGap(saved, "Fee", listOf(AnswerLine(AnswerAccount.Unknown, gbp, finer))),
            )) {
                assertEquals(TOO_PRECISE, database.applyRequest(ImportRequest(time = TIME, decisions = listOf(typed))).problems, "$typed")
            }
        }

    private fun FileBatch.with(batch: ImportBatch) = FileBatch(fileName, rows, batch, original)

    private fun currency(code: String) = AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode(code))))

    private fun ledger(test: suspend (LedgerDatabase) -> Unit) = runTest { withInMemoryLedger { test(it) } }

    private companion object {
        const val FINER = "-9.1234567890123456789"
        const val FINEST = "-9.123456789012345678"
        val TOO_PRECISE = listOf("An amount has more than 18 decimal places")
    }
}
