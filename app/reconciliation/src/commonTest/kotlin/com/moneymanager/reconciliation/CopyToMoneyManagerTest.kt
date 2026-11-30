package com.moneymanager.reconciliation

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.reconciliation.LegTransactionKind
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.importengineapi.CopyEnd
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.ReconciliationCopy
import com.moneymanager.importengineapi.RelationshipMutation
import com.moneymanager.tasks.Progress
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class CopyToMoneyManagerTest {
    private val btc = Currency(CurrencyId(1), code = "BTC", name = "BTC", scaleFactor = 1_000_000_000_000_000_000L)
    private val gbp = Currency(CurrencyId(2), code = "GBP", name = "GBP", scaleFactor = 1_000_000_000_000_000_000L)
    private val at = Instant.parse("2021-05-26T19:48:36Z")

    private val coinbaseWallet = AccountId(1)
    private val krakenWallet = AccountId(2)
    private val external = AccountId(3)
    private val nexoWallet = AccountId(4)
    private val coinbase = AccountId(10)
    private val kraken = AccountId(20)
    private val bank = AccountId(30)

    private val shadows =
        listOf(
            ShadowAccount(coinbaseWallet, "Koinly · Coinbase", "Koinly"),
            ShadowAccount(krakenWallet, "Koinly · Kraken", "Koinly"),
            ShadowAccount(external, "Koinly: External", "Koinly"),
            ShadowAccount(nexoWallet, "Koinly · Nexo", "Koinly"),
        )

    // Nexo is compared with two accounts, so a copy can't tell which one it means.
    private val links =
        listOf(
            ReconciliationLink(coinbaseWallet, coinbase),
            ReconciliationLink(krakenWallet, kraken),
            ReconciliationLink(nexoWallet, coinbase),
            ReconciliationLink(nexoWallet, kraken),
        )
    private val names = shadows.associate { it.accountId to it.name } + mapOf(coinbase to "Coinbase", kraken to "Kraken", bank to "Bank")

    private fun money(
        currency: Currency,
        whole: Long,
    ) = Money(BigInteger(whole.toString() + "0".repeat(18)), currency)

    private fun transferLeg(
        id: Long,
        account: AccountId,
        counterparty: AccountId,
        amount: Long,
    ) = ReconciliationLeg(id, LegTransactionKind.TRANSFER, at, "transfer $id", account, counterparty, money(btc, amount))

    // A transfer between two linked wallets is unmatched on each of them.
    private val sentFromCoinbase = listOf(transferLeg(5, coinbaseWallet, krakenWallet, -2))
    private val receivedOnKraken = listOf(transferLeg(5, krakenWallet, coinbaseWallet, 2))
    private val withdrawnToExternal = listOf(transferLeg(6, coinbaseWallet, external, -3))
    private val sentToNexo = listOf(transferLeg(8, coinbaseWallet, nexoWallet, -4))
    private val trade =
        listOf(
            ReconciliationLeg(7, LegTransactionKind.TRADE, at, "trade 7", coinbaseWallet, null, money(gbp, -500)),
            ReconciliationLeg(7, LegTransactionKind.TRADE, at, "trade 7", coinbaseWallet, null, money(btc, 1)),
        )

    private val movements = listOf(sentFromCoinbase, receivedOnKraken, withdrawnToExternal, sentToNexo, trade)
    private val plan = planCopies(movements, shadows, links, names)

    @Test
    fun `each copyable movement is planned once and the rest are counted by reason or by the account they need`() {
        assertEquals(listOf(sentFromCoinbase, trade), plan.copies.map { it.movement })
        val reason = assertIs<CopyPlan.Blocked>(planCopy(sentToNexo, shadows, links, names)).reason
        assertEquals(mapOf(reason to 1), plan.blocked)
        assertEquals(1, plan.blockedCount)
        assertEquals(mapOf(CopyPlan.NeedsAccount(external, "Koinly: External") to 1), plan.needsAccount)
    }

    @Test
    fun `a movement to an account no link decides lands on the account chosen for it`() {
        val chosen = planCopies(movements, shadows, links, names, chosen = mapOf(external to bank, nexoWallet to bank))

        assertEquals(listOf(sentFromCoinbase, withdrawnToExternal, trade), chosen.copies.map { it.movement })
        val wire = chosen.copies[1].plan
        assertEquals(mapOf(external to bank), wire.chosen)
        assertEquals(CopyEnd.Real(bank), wire.transfers.single().to)
        // A wallet's own links decide where it lands, so a choice for it is no way round them.
        assertEquals(1, chosen.blockedCount)
        assertEquals(emptyMap(), chosen.needsAccount)
    }

    @Test
    fun `the transfer between two linked wallets is copied between their real accounts`() {
        val transfer =
            plan.copies
                .first()
                .plan.transfers
                .single()
        assertEquals(TransferId(5), transfer.copies)
        assertEquals(listOf(coinbase, kraken), listOf(transfer.from, transfer.to).map { (it as CopyEnd.Real).account })
    }

    /** Books each reconciliation copy as a new transaction numbered from 100 and records every batch. */
    private class CopyingEngine : ImportEngine {
        val batches = mutableListOf<ImportBatch>()

        override suspend fun import(
            batch: ImportBatch,
            onProgress: (suspend (Progress) -> Unit)?,
            batchSize: Int,
        ): ImportResult {
            batches += batch
            return ImportResult(copiedTransactionIds = List(batch.reconciliationCopies.size) { TradeId(100L + it) })
        }
    }

    @Test
    fun `one write books every copy and each movement is matched to its own copies`() =
        runTest {
            val engine = CopyingEngine()

            val chosen = planCopies(movements, shadows, links, names, chosen = mapOf(external to bank))
            val copies = engine.copyToMoneyManager(chosen.copies)

            assertEquals(listOf<List<TransactionId>>(listOf(TradeId(100)), listOf(TradeId(101)), listOf(TradeId(102))), copies)
            assertEquals(
                listOf(
                    ReconciliationCopy(TransferId(5)),
                    ReconciliationCopy(TransferId(6), mapOf(external to bank)),
                    ReconciliationCopy(TradeId(7)),
                ),
                engine.batches
                    .single {
                        it.reconciliationCopies.isNotEmpty()
                    }.reconciliationCopies,
            )
            assertEquals(
                listOf(
                    listOf(TransferId(5), TradeId(100)),
                    listOf(TransferId(6), TradeId(101)),
                    listOf(TradeId(7), TradeId(102)),
                ),
                engine.batches
                    .last()
                    .relationshipMutations
                    .filterIsInstance<RelationshipMutation.Create>()
                    .map { create -> create.members.map { it.transactionId } },
            )
        }

    @Test
    fun `a side chosen to be the wallets own account is refused`() {
        assertEquals(
            CopyPlan.Blocked("Both sides would be Coinbase"),
            planCopy(withdrawnToExternal, shadows, links, names, chosen = mapOf(external to coinbase)),
        )
    }
}
