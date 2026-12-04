package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class CurveFundingReconciliationE2ETest : CurveCsvFixture() {
    @Test
    fun curveCsvRow_isAChainThroughCurve_supersedingTheCardsGuessedMerchant_andForeignRowStandsAlone() =
        runDbTest {
            // Underlying card statement: a Curve payment forwarded to the crypto.com card. The
            // pass-through detector expands it into Crypto.com Card -> Curve (funding) and
            // Curve -> Amazon (spend, described "Amazon").
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            assertEquals(1, transfersBetween("Curve", "Amazon").size, "card import creates the spend leg")

            // Curve's own export: the same GBP spend under its own merchant name, plus a foreign-currency
            // spend with no card counterpart. The card isn't registered to any account.
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "AMZN Mktp UK", "GBP", "12.99"),
                        curveRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                    ),
                )
            val result = applyAll(listOf(curve))
            assertEquals(1, result.filesImported)
            assertEquals(0, result.filesSkippedNoStrategy, "the Curve file matches the Curve CSV strategy")
            assertEquals(0, result.filesFailed)
            repositories.maintenanceService.refreshMaterializedViews()

            // The Curve row is the chain "Curve card 7721" -> Curve -> AMZN Mktp UK. Its movement into Curve is
            // the card's funding leg again, so it is excluded and linked to it; its merchant leg names the
            // real merchant and supersedes the card's guess, which is excluded.
            val placeholderLeg = transfersBetween("Curve card 7721", "Curve").single { it.amount.asset.code == "GBP" }
            assertTrue(placeholderLeg.isExcluded(), "the card's funding leg stays the record of the money into Curve")
            val fundingLeg = transfersBetween("Crypto.com Card", "Curve").single()
            assertTrue(!fundingLeg.isExcluded())
            val link =
                repositories.relationshipRepository
                    .getByTransaction(placeholderLeg.id)
                    .first()
                    .filter { it.relationshipType.name == "reconciled" }
            assertTrue(link.any { it.related == fundingLeg.id }, "the placeholder leg is linked to the card's funding leg")
            assertTrue(!transfersBetween("Curve", "AMZN Mktp UK").single().isExcluded(), "Curve's merchant leg is counted")
            assertTrue(transfersBetween("Curve", "Amazon").single().isExcluded(), "the card's guessed merchant leg is superseded")
            assertCurveNetsToZero()
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-12.99")))

            // The foreign-currency row has no card counterpart, so its placeholder funds it — in EUR, keeping
            // Curve's real FX amount — and Curve still nets to zero.
            val mavroni = transfersBetween("Curve", "Mavroni").single()
            assertEquals("EUR", mavroni.amount.asset.code)
            assertEquals("50", mavroni.amount.toDisplayValue().toString())
            assertTrue(!mavroni.isExcluded(), "the foreign-currency spend is counted")
            assertTrue(!transfersBetween("Curve card 7721", "Curve").single { it.amount.asset.code == "EUR" }.isExcluded())
            assertCurveNetsToZero("EUR")
        }

    @Test
    fun curveCsvRow_reconcilesAgainstFundingLegByCardNumber_evenWhenMerchantDiffers() =
        runDbTest {
            // The card statement records the Curve charge as "Crv*Sainsburys London"; the pass-through
            // makes a funding leg (Crypto.com Card -> Curve) and a spend leg (Curve -> "Sainsburys London").
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            // Register the funding card's last-4 on the Crypto.com Card account (as a user would).
            registerCryptoComCard("7721")

            // A second row is funded by an unregistered card (1142) with no counterpart anywhere.
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        curveRow("2", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142"),
                    ),
                )
            assertEquals(1, applyAll(listOf(curve)).filesImported)
            repositories.maintenanceService.refreshMaterializedViews()

            // The 7721 row's movement into Curve reconciled against the funding leg identified by the card
            // number; its merchant leg supersedes the card's.
            val placeholderLeg = transfersBetween("Curve card 7721", "Curve").single()
            assertTrue(placeholderLeg.isExcluded(), "the 7721 row's funding is the card's funding leg")
            val fundingLeg = transfersBetween("Crypto.com Card", "Curve").single()
            val link =
                repositories.relationshipRepository
                    .getByTransaction(placeholderLeg.id)
                    .first()
                    .first { it.relationshipType.name == "reconciled" && it.related == fundingLeg.id }
            assertEquals(placeholderLeg.id, link.primary)
            assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
            assertTrue(transfersBetween("Curve", "Sainsburys London").single().isExcluded())

            // The 1142 row has no counterpart: its placeholder funds it, and the spend counts.
            assertTrue(!transfersBetween("Curve card 1142", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Curve", "ALDI").single().isExcluded(), "unregistered-card row is counted")
            assertEquals(0, countedBalance("Curve card 1142").compareTo(BigDecimal("-31.25")))
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-22.93")), "the card account is untouched")
            assertCurveNetsToZero()
        }

    @Test
    fun curveCsvImportedFirst_thenTheCard_reachesTheSameResult() =
        runDbTest {
            registerCardAccount()
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        curveRow("2", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142"),
                    ),
                )
            assertEquals(1, applyAll(listOf(curve)).filesImported)
            // No funding leg exists yet, so even the registered card's row is funded by its placeholder,
            // leaving the card account as its own statement says (only the warm-up row's -3.00).
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-3.00")))
            assertCurveNetsToZero()

            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            repositories.maintenanceService.refreshMaterializedViews()

            // The card's funding leg replaces the placeholder; Curve's merchant leg stays the record.
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Crypto.com Card", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
            assertTrue(transfersBetween("Curve", "Sainsburys London").single().isExcluded())
            assertTrue(!transfersBetween("Curve card 1142", "Curve").single().isExcluded())
            assertEquals(0, countedBalance("Crypto.com Card").compareTo(BigDecimal("-25.93")))
            assertCurveNetsToZero()
        }

    @Test
    fun curveTransactionsExport_reconcilesByCard_tracksCurveCash_andSkipsOverlap() =
        runDbTest {
            val card =
                stage(
                    "card_transactions_record_20260510_100000.csv",
                    cardHeaders,
                    listOf(cardRow("2026-05-02 11:05:08", "Crv*Lastpasscom London", "-32.31")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)

            val rows =
                listOf(
                    transactionsRow(
                        "2026-05-02 11:05:01",
                        "Lastpass.com",
                        "32.31",
                        foreign = "43.2" to "USD",
                        fees = "Weekend Currency Conversion Fee: £0.48",
                    ),
                    transactionsRow("2026-05-03 09:00:00", "Curve Cash: Deliveroo", "25", "CPT", "Curve Cash", last4 = "", type = ""),
                    transactionsRow("2026-05-04 09:00:00", "Amazon", "208", "CPT", "Curve Cash", last4 = "", foreign = "2.08" to "GBP"),
                )
            val first = stage("Transactions 20260101-20260505.csv", transactionsHeaders, rows)
            // A later export covering the same period repeats every row.
            val overlap = stage("Transactions 20260101-20260601.csv", transactionsHeaders, rows.reversed())
            val result = applyAll(listOf(first, overlap))
            assertEquals(0, result.filesSkippedNoStrategy, "both files match the Curve Transactions strategy")
            assertEquals(0, result.filesFailed)

            // The card is unassigned, so the Card Last-4 tab lists it — but the card's movement into Curve
            // already reconciles the row on its own, and Curve's merchant leg supersedes the card's guess.
            assertEquals(listOf("7721" to 2), unmatchedFundingReferences().map { it.value to it.rowCount })
            val lastpass = transfersBetween("Curve", "Lastpass.com").single()
            assertEquals("32.31", lastpass.amount.toDisplayValue().toString())
            assertEquals("GBP", lastpass.amount.asset.code)
            assertTrue(!lastpass.isExcluded())
            val funding = transfersBetween("Curve card 7721", "Curve").single()
            assertTrue(funding.isExcluded())
            assertTrue(funding.attributes.any { it.attributeType.name == "curve-fee" })
            assertTrue(transfersBetween("Curve", "Lastpasscom London").single().isExcluded())
            assertCurveNetsToZero()

            // Curve Cash is tracked in points: earned from Curve Cashback, then spent on a merchant.
            val earned = transfersBetween("Curve Cashback", "Curve Cash").single()
            assertEquals("CURVECASH", earned.amount.asset.code)
            assertEquals("25", earned.amount.toDisplayValue().toString())
            val spent = transfersBetween("Curve Cash", "Amazon").single()
            assertEquals("208", spent.amount.toDisplayValue().toString())
            // Points never pass through the Curve conduit.
            assertEquals(0, countedBalance("Curve", "CURVECASH").compareTo(BigDecimal.ZERO))
            assertEquals(0, countedBalance("Curve Cash", "CURVECASH").compareTo(BigDecimal("-183")))

            // Assigning the card changes nothing more: the row is already reconciled.
            registerCryptoComCard("7721")
            reimport(first.id)
            repositories.maintenanceService.refreshMaterializedViews()
            assertTrue(unmatchedFundingReferences().isEmpty())
            assertTrue(!transfersBetween("Curve", "Lastpass.com").single().isExcluded())
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())
            assertCurveNetsToZero()
        }
}
