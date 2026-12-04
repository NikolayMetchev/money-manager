package com.moneymanager.database.importer
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.importengineapi.createTrade
import com.moneymanager.importengineapi.deleteTransaction
import com.moneymanager.importengineapi.updateTrade
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

internal class ImportEngineTransactionWriteTest : ImportEngineDbFixture() {
    @Test
    fun manualTradeEditUpdatesTheExistingTrade() =
        runDbTest {
            val accountId = createSourceAccount()
            val currencies = repositories.currencyRepository.getAllCurrencies().first()
            val gbp = currencies.first { it.code == "GBP" }
            val eur = currencies.first { it.code == "EUR" }
            val engine = repositories.importEngine
            val tradeId =
                engine.createTrade(
                    timestamp = baseTime,
                    description = "Original trade",
                    fromAccountId = accountId,
                    fromAmount = Money(500, gbp),
                    toAccountId = accountId,
                    toAmount = Money(200, eur),
                )
            val original = repositories.tradeRepository.getTradeById(tradeId).first()!!

            engine.updateTrade(
                original.copy(
                    timestamp = baseTime + 1.hours,
                    description = "Edited trade",
                    from = Money(600, gbp),
                    to = Money(250, eur),
                ),
            )

            val updated = repositories.tradeRepository.getTradeById(tradeId).first()!!
            assertEquals(tradeId, updated.id)
            assertEquals(baseTime + 1.hours, updated.timestamp)
            assertEquals("Edited trade", updated.description)
            assertEquals(Money(600, gbp), updated.from)
            assertEquals(Money(250, eur), updated.to)
            assertEquals(2L, updated.revisionId)
        }

    @Test
    fun deleteTransactionRemovesATrade() =
        runDbTest {
            val accountId = createSourceAccount()
            val currencies = repositories.currencyRepository.getAllCurrencies().first()
            val gbp = currencies.first { it.code == "GBP" }
            val eur = currencies.first { it.code == "EUR" }
            val engine = repositories.importEngine
            val tradeId =
                engine.createTrade(
                    timestamp = baseTime,
                    description = "Trade to delete",
                    fromAccountId = accountId,
                    fromAmount = Money(500, gbp),
                    toAccountId = accountId,
                    toAmount = Money(200, eur),
                )
            assertTrue(repositories.tradeRepository.getTradeById(tradeId).first() != null)

            engine.deleteTransaction(tradeId)

            assertNull(repositories.tradeRepository.getTradeById(tradeId).first())
        }

    @Test
    fun deleteTransactionRemovesATransfer() =
        runDbTest {
            val sourceId = createSourceAccount()
            val created =
                repositories.importEngine.import(
                    batchWithCounterparty(sourceId, gbp(), "Transfer to delete", Source.Manual),
                )
            val transferId = created.createdTransferIds.values.single()
            assertTrue(repositories.transactionRepository.getTransactionById(transferId.id).first() != null)

            repositories.importEngine.deleteTransaction(transferId)

            assertNull(repositories.transactionRepository.getTransactionById(transferId.id).first())
        }
}
