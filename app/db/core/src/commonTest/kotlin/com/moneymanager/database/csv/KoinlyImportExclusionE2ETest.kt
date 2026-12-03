package com.moneymanager.database.csv

import com.moneymanager.importengineapi.setTradeExcluded
import com.moneymanager.test.database.planFile
import com.moneymanager.test.database.reimports
import com.moneymanager.test.database.runPlan
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class KoinlyImportExclusionE2ETest : KoinlyReconciliationFixture() {
    @Test
    fun everyKoinlyRowLandsOnShadowAccounts() =
        runDbTest {
            val result =
                applyAll(
                    listOf(stage("transactions.csv", listOf(binanceReward, coinbaseDeposit, coinbaseTrade, walletTransfer, withdrawal))),
                )
            assertEquals(1, result.filesImported)

            val shadow = shadowIds()
            val accounts = repositories.accountRepository.getAllAccounts().first()
            // Nothing outside the shadow set exists: Koinly created no real accounts at all.
            assertEquals(accounts.map { it.id }.toSet(), shadow)
            assertEquals(
                setOf(
                    "Koinly · Binance",
                    "Koinly · Coinbase",
                    "Koinly · Coinbase Pro",
                    "Koinly: reward",
                    "Koinly: External",
                    "Koinly · Coinbase Fees",
                    "Koinly · Coinbase Pro Fees",
                ),
                accounts.map { it.name }.toSet(),
            )

            assertEquals("0.00051544", balanceOf("Koinly · Binance", "ADA"))
            // 1000 deposited - 492.66 traded - 7.34 fee - 100 withdrawn.
            assertEquals("400", balanceOf("Koinly · Coinbase", "GBP"))
            // Koinly's legacy KNCL ticker is aliased onto KNC.
            assertEquals("358.32414347", balanceOf("Koinly · Coinbase", "KNC"))
            assertEquals("47", balanceOf("Koinly · Coinbase", "AMP"))
            // The transfer's fee was paid in a third asset.
            assertEquals("-0.5", balanceOf("Koinly · Coinbase Pro", "BNB"))
            assertEquals("0.5", balanceOf("Koinly · Coinbase Pro Fees", "BNB"))
            assertNotNull(repositories.cryptoRepository.getCryptoAssetByCode("KNC").first())
            assertNull(repositories.cryptoRepository.getCryptoAssetByCode("KNCL").first())
        }

    @Test
    fun aDepositsFeeIsChargedToItsWallet() =
        runDbTest {
            val deposit =
                row(
                    "ID (read-only)" to "K9",
                    "Date (UTC)" to "2021-06-23 10:02:14",
                    "Type" to "deposit",
                    "To Wallet (read-only)" to "Coinbase;coinbase",
                    "To Amount" to "47.0",
                    "To Currency" to "AMP;9984",
                    "Fee Amount" to "0.5",
                    "Fee Currency" to "BNB;1749",
                )

            applyAll(listOf(stage("transactions.csv", listOf(deposit))))

            assertEquals("47", balanceOf("Koinly · Coinbase", "AMP"))
            assertEquals("-47", balanceOf("Koinly: External", "AMP"))
            assertEquals("-0.5", balanceOf("Koinly · Coinbase", "BNB"))
            assertNull(balanceOf("Koinly: External", "BNB"))
            assertEquals("0.5", balanceOf("Koinly · Coinbase Fees", "BNB"))
        }

    @Test
    fun `an export without Parent ID links no rows`() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(binanceReward, coinbaseDeposit, coinbaseTrade, walletTransfer, withdrawal))))

            val transfers =
                repositories.accountRepository
                    .getAllAccounts()
                    .first()
                    .flatMap { repositories.transactionRepository.getTransactionsByAccount(it.id).first() }
            // Only the transfer's fee is related to anything: the optional Parent ID column isn't there, so no row joins a family.
            val parentLinks =
                repositories.relationshipRepository.getByTransactions(transfers.map { it.id }).filter {
                    it.relationshipType.name ==
                        "parent"
                }
            assertEquals(emptyList(), parentLinks)
        }

    @Test
    fun deletedRowsAreImportedButExcluded() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(coinbaseDeposit, coinbaseTrade.deleted(), walletTransfer.deleted()))))

            // Only the live deposit counts: the deleted trade, its fee and the deleted transfer (with its
            // fee in a third asset) are all present but excluded.
            assertEquals("1000", balanceOf("Koinly · Coinbase", "GBP"))
            assertNull(balanceOf("Koinly · Coinbase", "KNC"))
            assertNull(balanceOf("Koinly · Coinbase", "AMP"))
            assertNull(balanceOf("Koinly · Coinbase Pro Fees", "BNB"))
            val coinbase = assertNotNull(accountByName("Koinly · Coinbase")).id
            assertEquals(1, repositories.tradeRepository.countTradesByAccount(coinbase))
            // Deposit (live); trade debit + credit, trade fee, incoming transfer (all excluded).
            val legs = repositories.reconciliationLinkRepository.getLegs(setOf(coinbase))
            assertEquals(1, legs.count { !it.isExcluded })
            assertEquals(4, legs.count { it.isExcluded })
        }

    @Test
    fun aLaterExportThatUndeletesRowsBringsThemBack() =
        runDbTest {
            applyAll(
                listOf(stage("old.csv", listOf(coinbaseDeposit, coinbaseTrade.deleted(), withdrawal.deleted(), walletTransfer.deleted()))),
            )
            assertEquals("1000", balanceOf("Koinly · Coinbase", "GBP"))
            assertNull(balanceOf("Koinly · Coinbase Pro Fees", "BNB"))

            // The newer export has the trade and the withdrawal back: they're re-imported as the same
            // trade/transfer, and their exclusion is lifted.
            applyAll(listOf(stage("new.csv", listOf(coinbaseDeposit, coinbaseTrade, withdrawal, walletTransfer))))
            // The transfer's fee leg follows it back into the balances.
            assertEquals("0.5", balanceOf("Koinly · Coinbase Pro Fees", "BNB"))

            assertEquals("400", balanceOf("Koinly · Coinbase", "GBP"))
            assertEquals("358.32414347", balanceOf("Koinly · Coinbase", "KNC"))
            val coinbase = assertNotNull(accountByName("Koinly · Coinbase")).id
            assertEquals(1, repositories.tradeRepository.countTradesByAccount(coinbase))
        }

    @Test
    fun aTradeCanBeExcludedAndRestoredByHand() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(coinbaseDeposit, coinbaseTrade))))
            val coinbase = assertNotNull(accountByName("Koinly · Coinbase")).id
            val trade =
                repositories.tradeRepository
                    .getTradesByAccount(coinbase)
                    .first()
                    .single()

            repositories.importEngine.setTradeExcluded(trade.id, "duplicate")
            assertNull(balanceOf("Koinly · Coinbase", "KNC"))
            assertEquals(
                listOf("excluded" to "duplicate"),
                repositories.tradeRepository
                    .getAttributes(trade.id)
                    .first()
                    .filter { it.attributeType.name == "excluded" }
                    .map { it.attributeType.name to it.value },
            )

            repositories.importEngine.setTradeExcluded(trade.id, null)
            assertEquals("358.32414347", balanceOf("Koinly · Coinbase", "KNC"))
        }

    @Test
    fun aManualExclusionSurvivesReimportingTheLiveRow() =
        runDbTest {
            applyAll(listOf(stage("a.csv", listOf(coinbaseDeposit, coinbaseTrade))))
            val coinbase = assertNotNull(accountByName("Koinly · Coinbase")).id
            val trade =
                repositories.tradeRepository
                    .getTradesByAccount(coinbase)
                    .first()
                    .single()
            repositories.importEngine.setTradeExcluded(trade.id, "duplicate of another wallet")

            // Koinly owns `excluded`, but only the value it writes ("deleted in Koinly"): an overlapping
            // export with the row live must leave the user's own exclusion alone.
            applyAll(listOf(stage("b.csv", listOf(coinbaseDeposit, coinbaseTrade))))

            assertNull(balanceOf("Koinly · Coinbase", "KNC"))
        }

    @Test
    fun aHandExclusionOfATradeSurvivesReimportingItsFile() =
        runDbTest {
            val file = stage("a.csv", listOf(coinbaseDeposit, coinbaseTrade))
            applyAll(listOf(file))
            val trade = koinlyTrade()
            repositories.importEngine.setTradeExcluded(trade.id, "duplicate of another wallet")

            val reimports = repositories.reimports(maintenance)
            val plan = reimports.planFile(file.id)
            assertEquals(1, plan.rerunFiles.sumOf { it.tradeIds.size })
            val result = reimports.runPlan(plan)

            assertTrue(result.plan.releasedOverrides.isEmpty(), "the exclusion is an override on the kept id: ${result.plan}")
            val recreated = koinlyTrade()
            assertEquals(trade.id, recreated.id, "the re-import gave the trade its id back")
            assertEquals("duplicate of another wallet", excludedReason(recreated.id))
            assertNull(balanceOf("Koinly · Coinbase", "KNC"))

            // Kept by hand again, so a second re-import keeps it too.
            val again = reimports.planFile(file.id)
            reimports.runPlan(again)
            assertEquals("duplicate of another wallet", excludedReason(koinlyTrade().id))
        }

    @Test
    fun anExclusionRemovedByHandStaysRemovedAfterReimport() =
        runDbTest {
            val file = stage("a.csv", listOf(coinbaseDeposit, coinbaseTrade.deleted()))
            applyAll(listOf(file))
            assertEquals("deleted in Koinly", excludedReason(koinlyTrade().id))
            repositories.importEngine.setTradeExcluded(koinlyTrade().id, null)

            val reimports = repositories.reimports(maintenance)
            val plan = reimports.planFile(file.id)
            reimports.runPlan(plan)

            assertNull(excludedReason(koinlyTrade().id), "the import's exclusion is lifted again")
            assertEquals("358.32414347", balanceOf("Koinly · Coinbase", "KNC"))
        }
}
