package com.moneymanager.database.importer
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportCategoryIntent
import com.moneymanager.importengineapi.ImportOperation
import com.moneymanager.importengineapi.ImportOrderIntent
import com.moneymanager.importengineapi.ImportTradeIntent
import com.moneymanager.importengineapi.LocalCategoryKey
import com.moneymanager.importengineapi.LocalOrderKey
import com.moneymanager.importengineapi.LocalTradeKey
import com.moneymanager.importengineapi.createCrypto
import com.moneymanager.importengineapi.createTrade
import com.moneymanager.test.database.createAccount
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

internal class ImportEngineTradeAndOrderTest : ImportEngineDbFixture() {
    @Test
    fun updateWithoutExistingIdFailsValidation() =
        runDbTest {
            assertFailsWith<IllegalArgumentException> {
                repositories.importEngine.import(
                    ImportBatch.manualEdits(
                        categories =
                            listOf(
                                ImportCategoryIntent(
                                    key = LocalCategoryKey("x"),
                                    source = Source.Manual,
                                    operation = ImportOperation.UPDATE,
                                    category = Category(id = 1, name = "X"),
                                ),
                            ),
                    ),
                )
            }
        }

    @Test
    fun cryptoTrade_createsCryptoAssetAndTrade_withFullPrecisionBalances() =
        runDbTest {
            val e = repositories.importEngine
            val bank = repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Bank", openingDate = baseTime))
            val wallet =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "ETH Wallet", openingDate = baseTime),
                )
            val gbp = repositories.currencyRepository.getCurrencyByCode("GBP").first()!!

            // Crypto asset created on demand via the engine; scale/name come from the registry.
            val ethId = e.createCrypto("ETH")
            val eth = repositories.cryptoRepository.getCryptoAssetById(ethId).first()!!
            assertEquals("Ethereum", eth.name)
            assertEquals(1_000_000_000_000_000_000L, eth.scaleFactor)

            // Buy 100 ETH for £250,000. 100 ETH = 1e20 wei — far beyond Long.MAX, must stay exact.
            val tradeId =
                e.createTrade(
                    timestamp = baseTime,
                    description = "Buy ETH",
                    fromAccountId = bank,
                    fromAmount = Money.fromDisplayValue("250000", gbp),
                    toAccountId = wallet,
                    toAmount = Money.fromDisplayValue("100", eth),
                )
            repositories.maintenanceService.refreshMaterializedViews()

            // The trade round-trips with both legs' assets.
            val trade = repositories.tradeRepository.getTradeById(tradeId).first()!!
            assertEquals("GBP", trade.from.asset.code)
            assertEquals("ETH", trade.to.asset.code)
            assertEquals(BigInteger("100000000000000000000"), trade.to.amount)

            // Balances reflect the trade's two legs at full precision.
            val balances = repositories.transactionRepository.getAccountBalances().first()
            val walletBalance = balances.first { it.accountId == wallet }.balance
            assertEquals("ETH", walletBalance.asset.code)
            assertEquals("100", walletBalance.toDisplayValue().toString())
            assertEquals(BigInteger("100000000000000000000"), walletBalance.amount)

            val bankBalance = balances.first { it.accountId == bank }.balance
            assertEquals("GBP", bankBalance.asset.code)
            assertEquals("-250000", bankBalance.toDisplayValue().toString())

            // The trade appears in the wallet's transaction list (running balance) as a +100 ETH row.
            val walletRows =
                repositories.transactionRepository
                    .getRunningBalanceByAccountPaginated(wallet, pageSize = 10, pagingInfo = null)
                    .items
            val tradeRow = walletRows.single { it.transactionId.id == tradeId.id }
            assertEquals("ETH", tradeRow.transactionAmount.asset.code)
            assertEquals(BigInteger("100000000000000000000"), tradeRow.transactionAmount.amount)
            assertEquals(bank, tradeRow.sourceAccountId)
            assertEquals(wallet, tradeRow.targetAccountId)
            // Each leg's row carries the other leg, so the list shows both sides: the wallet got its ETH for £250,000...
            assertEquals("-250000 " + gbp.code, tradeRow.counterAmount.text())
            // ...and the bank's £250,000 bought 100 ETH.
            val bankRow =
                repositories.transactionRepository
                    .getRunningBalanceByAccountPaginated(bank, pageSize = 10, pagingInfo = null)
                    .items
                    .single { it.transactionId.id == tradeId.id }
            assertEquals("100 " + eth.code, bankRow.counterAmount.text())
        }

    @Test
    fun sameAccountTrade_eachLegRowCarriesTheOtherLeg_andTransfersCarryNone() =
        runDbTest {
            val e = repositories.importEngine
            val exchange =
                repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Exchange", openingDate = baseTime))
            val bank = repositories.accountRepository.createAccount(Account(id = AccountId(0), name = "Bank", openingDate = baseTime))
            val gbp = repositories.currencyRepository.getCurrencyByCode("GBP").first()!!
            val eth = repositories.cryptoRepository.getCryptoAssetById(e.createCrypto("ETH")).first()!!
            createTransfer(
                Transfer(
                    id = TransferId(0),
                    timestamp = baseTime,
                    description = "Top up",
                    sourceAccountId = bank,
                    targetAccountId = exchange,
                    amount = Money.fromDisplayValue("1000", gbp),
                ),
            )
            val tradeId =
                e.createTrade(
                    timestamp = baseTime.plus(1.minutes),
                    description = "Buy ETH",
                    fromAccountId = exchange,
                    fromAmount = Money.fromDisplayValue("600", gbp),
                    toAccountId = exchange,
                    toAmount = Money.fromDisplayValue("0.25", eth),
                )
            repositories.maintenanceService.refreshMaterializedViews()

            val rows =
                repositories.transactionRepository
                    .getRunningBalanceByAccountPaginated(exchange, pageSize = 10, pagingInfo = null)
                    .items
            val gbpLeg = rows.single { it.transactionId.id == tradeId.id && it.transactionAmount.asset.code == "GBP" }
            val ethLeg = rows.single { it.transactionId.id == tradeId.id && it.transactionAmount.asset.code == "ETH" }
            assertEquals("0.25 " + eth.code, gbpLeg.counterAmount.text())
            assertEquals("-600 " + gbp.code, ethLeg.counterAmount.text())
            assertNull(rows.single { it.transactionId.id != tradeId.id }.counterAmount)
        }

    @Test
    fun orderIntents_upsertOrdersAndLinkFills_andStandaloneOrdersImport() =
        runDbTest {
            val e = repositories.importEngine
            val exchange =
                repositories.accountRepository.createAccount(
                    Account(id = AccountId(0), name = "Exchange", openingDate = baseTime),
                )
            val gbp = repositories.currencyRepository.getCurrencyByCode("GBP").first()!!
            val eth = repositories.cryptoRepository.getCryptoAssetById(e.createCrypto("ETH")).first()!!

            val tradeKey = LocalTradeKey("t1")
            val result =
                e.import(
                    ImportBatch(
                        trades =
                            listOf(
                                ImportTradeIntent(
                                    key = tradeKey,
                                    source = Source.Manual,
                                    timestamp = baseTime,
                                    description = "Buy ETH/GBP",
                                    fromAccountId = exchange,
                                    fromAmount = Money.fromDisplayValue("100", gbp),
                                    toAccountId = exchange,
                                    toAmount = Money.fromDisplayValue("0.05", eth),
                                ),
                            ),
                        orders =
                            listOf(
                                ImportOrderIntent(
                                    key = LocalOrderKey("o1"),
                                    source = Source.Manual,
                                    accountId = exchange,
                                    orderRef = "ref-1",
                                    side = "BUY",
                                    status = "FILLED",
                                    createdAt = baseTime,
                                    tradeKeys = listOf(tradeKey),
                                ),
                                // An order with no fills in the batch (open limit order) imports standalone.
                                ImportOrderIntent(
                                    key = LocalOrderKey("o2"),
                                    source = Source.Manual,
                                    accountId = exchange,
                                    orderRef = "ref-2",
                                    side = "SELL",
                                    status = "ACTIVE",
                                    createdAt = baseTime,
                                ),
                            ),
                    ),
                )

            val orders = repositories.exchangeOrderRepository.getOrdersByAccount(exchange).first()
            assertEquals(2, orders.size)
            val o1 = orders.single { it.orderRef == "ref-1" }
            val fills = repositories.exchangeOrderRepository.getFillTradesForOrder(o1.id).first()
            assertEquals(listOf(result.createdTradeIds.getValue(tradeKey)), fills.map { it.id })

            // A tradeKey that resolves to nothing in the batch must fail loudly, not drop the link.
            assertFailsWith<IllegalArgumentException> {
                e.import(
                    ImportBatch(
                        orders =
                            listOf(
                                ImportOrderIntent(
                                    key = LocalOrderKey("o3"),
                                    source = Source.Manual,
                                    accountId = exchange,
                                    orderRef = "ref-3",
                                    side = "BUY",
                                    createdAt = baseTime,
                                    tradeKeys = listOf(LocalTradeKey("missing")),
                                ),
                            ),
                    ),
                )
            }
        }

    private fun Money?.text() = this?.let { "${it.toDisplayValue()} ${it.asset.code}" }
}
