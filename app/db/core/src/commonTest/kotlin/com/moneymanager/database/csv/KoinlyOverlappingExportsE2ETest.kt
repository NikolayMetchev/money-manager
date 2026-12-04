package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.csv.ImportStatus
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.LocalTransactionKey
import com.moneymanager.importengineapi.MaterializationRequest
import com.moneymanager.importengineapi.ObservationMutation
import com.moneymanager.importengineapi.ObservationTransaction
import com.moneymanager.importengineapi.createAccount
import com.moneymanager.importengineapi.setReconciliationLinks
import com.moneymanager.reconciliation.reconcile
import com.moneymanager.test.database.reimportFile
import com.moneymanager.test.database.reimports
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class KoinlyOverlappingExportsE2ETest : KoinlyReconciliationFixture() {
    @Test
    fun overlappingExportsDedupe() =
        runDbTest {
            applyAll(listOf(stage("a.csv", listOf(binanceReward, coinbaseDeposit, coinbaseTrade))))
            applyAll(listOf(stage("b.csv", listOf(coinbaseDeposit, coinbaseTrade, withdrawal))))

            assertEquals("400", balanceOf("Koinly · Coinbase", "GBP"))
            assertEquals("358.32414347", balanceOf("Koinly · Coinbase", "KNC"))
        }

    @Test
    fun overlappingExportsShareTheWithdrawalFeeAfterReimport() =
        runDbTest {
            val first = stage("a.csv", listOf(walletTransfer))
            val second = stage("b.csv", listOf(coinbaseDeposit, walletTransfer))
            applyAll(listOf(first))
            applyAll(listOf(second))

            val feeAccount = assertNotNull(accountByName("Koinly · Coinbase Pro Fees")).id
            val fee = transfersOn(feeAccount).single()
            val observations = repositories.observationRepository
            assertEquals(2, observations.getObservationsOfTransaction(fee.id).size)

            // Force both re-runs to exercise observation reservations even when the files are unchanged.
            val reruns = repositories.reimports(maintenance, skipUnchanged = false)
            for (file in listOf(first, second)) {
                reruns.reimportFile(file.id)
                assertEquals(listOf(fee.id), transfersOn(feeAccount).map { it.id })
                assertEquals(2, observations.getObservationsOfTransaction(fee.id).size)
            }
        }

    @Test
    fun matchSyncRepairsAWithdrawalFeeSplitByAnEarlierImport() =
        runDbTest {
            val first = stage("a.csv", listOf(walletTransfer))
            val second = stage("b.csv", listOf(walletTransfer))
            applyAll(listOf(first))
            applyAll(listOf(second))

            val feeAccount = assertNotNull(accountByName("Koinly · Coinbase Pro Fees")).id
            val feeId = transfersOn(feeAccount).single().id
            val observations = repositories.observationRepository
            val feeObservation = observations.getObservationsOfTransaction(feeId).first()
            val engine = repositories.importEngine
            val duplicateKey = LocalTransactionKey("duplicate-fee")
            val duplicateId =
                engine
                    .import(
                        ImportBatch(
                            observationMutations =
                                listOf(
                                    ObservationMutation.Upsert(
                                        feeObservation.owner,
                                        feeObservation.slot,
                                        ObservationTransaction.New(duplicateKey),
                                        feeObservation.content,
                                    ),
                                ),
                            materialization = MaterializationRequest(Source.Reconciler),
                        ),
                    ).materialization.newTransactionIds
                    .getValue(duplicateKey)
            val relationship = repositories.relationshipRepository.getByTransactions(listOf(feeId)).single()

            val result = engine.import(ImportBatch(syncMatches = true))

            assertEquals(setOf(duplicateId), result.matchSync.deleted)
            assertEquals(listOf(feeId), transfersOn(feeAccount).map { it.id })
            assertEquals(2, observations.getObservationsOfTransaction(feeId).size)
            assertEquals(relationship, repositories.relationshipRepository.getByTransactions(listOf(feeId)).single())
            assertEquals(
                ImportStatus.IMPORTED,
                repositories.csvImportRepository
                    .getImportRows(first.id, limit = 1, offset = 0)
                    .single()
                    .importStatus,
            )
        }

    @Test
    fun realImportsAreNotDedupedAgainstShadowData() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(binanceReward))))
            // The very same reward, now from Binance's own export.
            val binanceHeaders = listOf("User_ID", "UTC_Time", "Account", "Operation", "Coin", "Change", "Remark")
            val binanceFile =
                repositories.csvImportRepository.createImport(
                    fileName = "binance.csv",
                    headers = binanceHeaders,
                    rows = listOf(listOf("53064551", "2021-05-15 00:56:32", "Spot", "Staking Rewards", "ADA", "0.00051544", "")),
                    fileChecksum = "checksum-binance",
                    fileLastModified = now,
                )
            applyAll(listOf(repositories.csvImportRepository.getImport(binanceFile).first()!!))

            assertEquals("0.00051544", balanceOf("Binance", "ADA"))
            assertEquals("0.00051544", balanceOf("Koinly · Binance", "ADA"))
        }

    @Test
    fun shadowBatchesRefuseRealAccounts() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(binanceReward))))
            val real =
                repositories.importEngine.createAccount(
                    Account(id = AccountId(0), name = "Binance", openingDate = now),
                    Source.Manual,
                )
            val shadow = assertNotNull(accountByName("Koinly · Binance")).id
            val ada = assertNotNull(repositories.cryptoRepository.getCryptoAssetByCode("ADA").first())

            assertFailsWith<IllegalArgumentException> {
                repositories.importEngine.import(
                    ImportBatch(
                        shadowSource = "Koinly",
                        transfers =
                            listOf(
                                ImportTransfer(
                                    source = Source.Manual,
                                    fromAccount = AccountRef.Existing(shadow),
                                    toAccount = AccountRef.Existing(real),
                                    timestamp = Instant.parse("2022-01-01T00:00:00Z"),
                                    amount = Money.fromDisplayValue(BigDecimal("1"), ada),
                                ),
                            ),
                    ),
                )
            }
        }

    @Test
    fun linksAreValidatedAndDriveMatching() =
        runDbTest {
            applyAll(listOf(stage("transactions.csv", listOf(binanceReward, coinbaseDeposit))))
            val shadowBinance = assertNotNull(accountByName("Koinly · Binance")).id
            val shadowCoinbase = assertNotNull(accountByName("Koinly · Coinbase")).id
            val rewards =
                repositories.importEngine.createAccount(
                    Account(id = AccountId(0), name = "Binance Staking Rewards", openingDate = now),
                    Source.Manual,
                )
            val binance =
                repositories.importEngine.createAccount(
                    Account(id = AccountId(0), name = "Binance", openingDate = now),
                    Source.Manual,
                )
            val ada = assertNotNull(repositories.cryptoRepository.getCryptoAssetByCode("ADA").first())
            repositories.importEngine.import(
                ImportBatch(
                    transfers =
                        listOf(
                            ImportTransfer(
                                source = Source.Manual,
                                fromAccount = AccountRef.Existing(rewards),
                                toAccount = AccountRef.Existing(binance),
                                timestamp = Instant.parse("2021-05-15T00:56:32Z"),
                                amount = Money.fromDisplayValue(BigDecimal("0.00051544"), ada),
                            ),
                        ),
                ),
            )

            // A shadow account can't be a link target.
            assertFailsWith<IllegalArgumentException> {
                repositories.importEngine.setReconciliationLinks(
                    shadowBinance,
                    setOf(shadowCoinbase),
                )
            }
            repositories.importEngine.setReconciliationLinks(shadowBinance, setOf(binance))

            val reconciliation = repositories.reconciliationLinkRepository
            val links = reconciliation.getLinks().first()
            val shadow = shadowIds()
            val result =
                reconcile(
                    sourceLegs = reconciliation.getLegs(shadow),
                    links = links,
                    realLegs = reconciliation.getLegs(links.map { it.realAccountId }.toSet()),
                )
            assertEquals(1, result.matched.size)
            // The Coinbase wallet is unlinked, so its deposit is out of scope rather than "missing".
            assertTrue(result.missingInMm.isEmpty())
            assertTrue(result.missingInSource.isEmpty())
            assertTrue("Koinly" in reconciliation.getSources().first().map { it.name })
            assertNull(accountByName("Koinly · Binance")?.takeIf { it.id !in shadow })
        }
}
