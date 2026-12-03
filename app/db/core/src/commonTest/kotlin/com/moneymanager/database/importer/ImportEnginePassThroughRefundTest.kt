package com.moneymanager.database.importer
import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.importengineapi.DedupePolicy
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportRowKey
import com.moneymanager.importengineapi.LocalAccountKey
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

internal class ImportEnginePassThroughRefundTest : ImportEngineDbFixture() {
    @Test
    fun passThrough_incomingRefund_reversesLegsAndLinksToChargeInSameBatch() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )
            assertEquals(2, result.transfersImported)

            val accounts = repositories.accountRepository.getAllAccounts().first()
            val curveId = accounts.first { it.name == "Curve" }.id
            val merchantId = accounts.first { it.name == "Navan" }.id

            // The refund's funding leg runs conduit -> card and its spend leg merchant -> conduit.
            val refundFundingId = result.createdTransferIds.getValue(ImportRowKey.CsvRow(1))
            val refundFunding =
                repositories.transactionRepository
                    .getTransactionById(refundFundingId.id)
                    .first()!!
            assertEquals(curveId, refundFunding.sourceAccountId)
            assertEquals(cardId, refundFunding.targetAccountId)
            val refundSpendId = spendLegOf(refundFundingId)
            val refundSpend = repositories.transactionRepository.getTransactionById(refundSpendId.id).first()!!
            assertEquals(merchantId, refundSpend.sourceAccountId)
            assertEquals(curveId, refundSpend.targetAccountId)

            // Charge + refund cancel out on both the conduit and the merchant.
            listOf(curveId, merchantId).forEach { accountId ->
                val net =
                    repositories.transactionRepository
                        .getTransactionsByAccount(accountId)
                        .first()
                        .fold(BigInteger.ZERO) { acc, t ->
                            acc +
                                when (accountId) {
                                    t.targetAccountId -> t.amount.amount
                                    t.sourceAccountId -> -t.amount.amount
                                    else -> BigInteger.ZERO
                                }
                        }
                assertEquals(BigInteger.ZERO, net, "account $accountId should net to zero")
            }

            // The refund's spend leg (id1) links to the original charge's spend leg (id2) via the
            // seeded reversal relationship type.
            val chargeSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val reversal = reversalLinksOf(refundSpendId).single()
            assertEquals(refundSpendId, reversal.primary)
            assertEquals(chargeSpendId, reversal.related)
            // The seeded reversal relationship type carries id 4 (see StaticSeed.sq).
            assertEquals(RelationshipTypeId(4), reversal.relationshipType.id)
        }

    @Test
    fun passThrough_refundInLaterImport_linksToPersistedCharge() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            val first =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false)),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )
            val second =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(
                                    0,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            val chargeSpendId = spendLegOf(first.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val refundSpendId = spendLegOf(second.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val reversal = reversalLinksOf(refundSpendId).single()
            assertEquals(refundSpendId, reversal.primary)
            assertEquals(chargeSpendId, reversal.related)
        }

    @Test
    fun passThrough_chainOfRefundsAndReversals_linksPairwiseConsumingEachLegOnce() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            // The observed Crypto.com sequence: charge, refund, refund reversal, refund again.
            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                                passThroughRow(
                                    2,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(2.hours),
                                    "Refund reversal: Crv*Navan",
                                    incoming = false,
                                ),
                                passThroughRow(
                                    3,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(3.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            val spendIds =
                (0L..3L).map { spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(it))) }
            // Pairwise: refund -> charge, reversal -> refund, second refund -> reversal.
            (1..3).forEach { i ->
                val reversal = reversalLinksOf(spendIds[i]).single { it.primary == spendIds[i] }
                assertEquals(spendIds[i - 1], reversal.related, "row $i should reverse row ${i - 1}")
            }
            // Each leg is consumed at most once: exactly 3 links, all id2s distinct.
            val allLinks = spendIds.flatMap { reversalLinksOf(it) }.distinct()
            assertEquals(3, allLinks.size)
            assertEquals(3, allLinks.map { it.related }.toSet().size)
        }

    @Test
    fun passThrough_refundInLaterChunk_linksAcrossChunkBoundary() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(36358, currency)

            // batchSize = 1 puts every row in its own chunk (own transaction), so the refund's in-batch
            // reversal target lives in an earlier chunk and must resolve to the already-created real id.
            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                    batchSize = 1,
                )
            assertEquals(2, result.transfersImported)

            val chargeSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(0)))
            val refundSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(1)))
            val reversal = reversalLinksOf(refundSpendId).single()
            assertEquals(refundSpendId, reversal.primary)
            assertEquals(chargeSpendId, reversal.related)
        }

    @Test
    fun passThrough_refundWithDifferentAmount_getsNoReversalLink() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, Money(36358, currency), baseTime, "Crv*Navan", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    Money(12345, currency),
                                    baseTime.plus(1.hours),
                                    "Refund: Crv*Navan",
                                    incoming = true,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            val refundSpendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(1)))
            assertTrue(reversalLinksOf(refundSpendId).isEmpty())
        }

    @Test
    fun passThrough_repeatChargesSameDirection_getNoReversalLink() =
        runDbTest {
            val cardId = createSourceAccount()
            val currency = gbp()
            val curve = LocalAccountKey("curve")
            val merchant = LocalAccountKey("merchant")
            val amount = Money(1400, currency)

            val result =
                repositories.importEngine.import(
                    ImportBatch(
                        transfers =
                            listOf(
                                passThroughRow(0, cardId, curve, merchant, amount, baseTime, "Crv*Zipcar Trip Oct05", incoming = false),
                                passThroughRow(
                                    1,
                                    cardId,
                                    curve,
                                    merchant,
                                    amount,
                                    baseTime.plus(1.hours),
                                    "Crv*Zipcar Trip Oct05",
                                    incoming = false,
                                ),
                            ),
                        dedupePolicy = DedupePolicy.None,
                        accountsToCreate = passThroughAccountIntents(curve, merchant),
                    ),
                )

            (0L..1L).forEach { row ->
                val spendId = spendLegOf(result.createdTransferIds.getValue(ImportRowKey.CsvRow(row)))
                assertTrue(reversalLinksOf(spendId).isEmpty(), "row $row must not link")
            }
        }
}
