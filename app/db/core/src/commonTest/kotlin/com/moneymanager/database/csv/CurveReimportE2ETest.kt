package com.moneymanager.database.csv

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.importengineapi.getOrCreateAttributeType
import com.moneymanager.importengineapi.updateCsvStrategy
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal class CurveReimportE2ETest : CurveCsvFixture() {
    @Test
    fun assigningUnmatchedCard_addsItToTheAccountSet_andReconcilesTheCurveSpend() =
        runDbTest {
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            assertEquals(1, applyAll(listOf(card)).filesImported)
            // The card account already owns another card, which the assignment must keep.
            registerCryptoComCard("9999")

            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93"),
                        curveRow("2", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142"),
                        curveRow("3", "2023-11-20", "TESCO", "GBP", "4.10", fundingCard = "1142"),
                    ),
                )
            assertEquals(1, applyAll(listOf(curve)).filesImported)

            val unmatched = unmatchedFundingReferences()
            assertEquals(listOf("7721" to 1, "1142" to 2), unmatched.map { it.value to it.rowCount })
            val reference = unmatched.first { it.value == "7721" }
            assertEquals(listOf(curve.id), reference.imports)
            assertEquals(listOf("Curve CSV"), reference.strategyNames)

            // A wrong pick first: the card lands on ALDI, and its row follows it there.
            val wrong = assignCards("7721" to "ALDI")
            assertEquals(1, wrong.filesImported)
            assertEquals(0, wrong.filesFailed)
            val typeId = repositories.importEngine.getOrCreateAttributeType(reference.attributeTypeName)
            val aldi = fundingReferences().single { it.value == "7721" }
            assertEquals(accountId("ALDI"), aldi.owner)
            assertTrue(aldi.ownedByToken)

            // Changing it takes the card off ALDI and gives it to the card account, which keeps its other card. 1142
            // joins the same account in the same apply, and the Curve file both reference is re-imported once.
            val cardAccountId = accountId("Crypto.com Card")
            val rerun = assignCards("7721" to "Crypto.com Card", "1142" to "Crypto.com Card")
            assertEquals(1, rerun.filesImported)
            assertEquals(0, rerun.filesFailed)
            assertTrue(
                repositories.accountAttributeRepository
                    .getByAccount(accountId("ALDI"))
                    .first()
                    .none { it.attributeType.id == typeId },
                "ALDI's emptied card attribute is deleted",
            )
            assertEquals(cardAccountId, fundingReferences().single { it.value == "7721" }.owner)

            val cardAttributes =
                repositories.accountAttributeRepository
                    .getByAccount(cardAccountId)
                    .first()
                    .filter { it.attributeType.id == typeId }
            assertEquals(listOf("9999 7721 1142"), cardAttributes.map { it.value }, "the card joins the account set")
            assertEquals(emptyList(), unmatchedFundingReferences().map { it.value })

            repositories.maintenanceService.refreshMaterializedViews()
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded(), "the 7721 row is reconciled")
            assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
            assertEquals(1, transfersBetween("Crypto.com Card", "Curve").size)
            assertCurveNetsToZero()
        }

    @Test
    fun reimport_afterCardRegistered_isANoOp() =
        runDbTest {
            // The card statement is imported, then the Curve file BEFORE any card is registered: the card's
            // movement into Curve reconciles the row anyway. Registering the card and re-importing changes
            // nothing, however often it runs.
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Sainsburys London", "-22.93")),
                )
            applyAll(listOf(card))
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(curveRow("1", "2023-11-19", "SAINSBURYS", "GBP", "22.93")),
                )
            applyAll(listOf(curve))
            assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())

            registerCryptoComCard("7721")
            repeat(2) {
                reimport(curve.id)
                repositories.maintenanceService.refreshMaterializedViews()
                assertTrue(transfersBetween("Curve card 7721", "Curve").single().isExcluded())
                assertTrue(!transfersBetween("Curve", "SAINSBURYS").single().isExcluded())
                assertTrue(transfersBetween("Curve", "Sainsburys London").single().isExcluded())
                assertCurveNetsToZero()
            }
        }

    @Test
    fun aStrategyCanNotStopSettingItsSourceAccountOrCurrency() =
        runDbTest {
            val builtIn =
                repositories.csvImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .first { it.name == "Curve CSV" }
            for (field in listOf(TransferField.SOURCE_ACCOUNT, TransferField.CURRENCY)) {
                assertNotNull(builtIn.config.fieldMappings[field], "Curve CSV sets $field")
                assertFailsWith<IllegalArgumentException>("dropping $field") {
                    repositories.importEngine.updateCsvStrategy(
                        builtIn.copy(config = builtIn.config.copy(fieldMappings = builtIn.config.fieldMappings - field)),
                    )
                }
            }
            assertEquals(
                builtIn.config,
                repositories.csvImportStrategyRepository
                    .getStrategyById(builtIn.id)
                    .first()
                    ?.config,
            )
        }

    @Test
    fun reimport_rewritesARowImportedAsAPlainSpend_intoAChain() =
        runDbTest {
            // A database that imported Curve's export before it was a conduit holds plain rows that never
            // pass through Curve. Re-importing with the conduit strategy rewrites them into chains.
            val builtIn =
                repositories.csvImportStrategyRepository
                    .getAllStrategies()
                    .first()
                    .first { it.name == "Curve CSV" }
            repositories.importEngine.updateCsvStrategy(
                builtIn.copy(
                    config =
                        builtIn.config.copy(
                            rules =
                                builtIn.config.rules.filterNot { rule ->
                                    rule.actions.any { it is RuleAction.ThroughConduit }
                                },
                        ),
                ),
            )
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(curveRow("1", "2023-11-19", "ALDI", "GBP", "31.25", fundingCard = "1142")),
                )
            applyAll(listOf(curve))
            assertTrue(transfersBetween("Curve", "ALDI").isEmpty())
            assertEquals(1, transfersBetween("Curve card 1142", "ALDI").size)

            repositories.importEngine.updateCsvStrategy(builtIn)
            reimport(curve.id)
            repositories.maintenanceService.refreshMaterializedViews()
            assertTrue(!transfersBetween("Curve card 1142", "Curve").single().isExcluded())
            assertTrue(!transfersBetween("Curve", "ALDI").single().isExcluded())
            assertTrue(transfersBetween("Curve card 1142", "ALDI").isEmpty())
            assertCurveNetsToZero()
            reimport(curve.id)
            assertEquals(1, transfersBetween("Curve", "ALDI").size)
        }

    @Test
    fun curveCsvRow_withIdenticalMerchant_countsTheSpendOnce() =
        runDbTest {
            // Same merchant text on both sides: the card's spend leg and the Curve row's merchant leg are
            // both Curve -> Amazon, £12.99. The spend still counts once and Curve nets to zero.
            val card =
                stage(
                    "card_transactions_record_20231120_210200.csv",
                    cardHeaders,
                    listOf(cardRow("2023-11-19 21:15:00", "Crv*Amazon", "-12.99")),
                )
            applyAll(listOf(card))

            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(curveRow("1", "2023-11-19", "Amazon", "GBP", "12.99")),
                )
            applyAll(listOf(curve))
            repositories.maintenanceService.refreshMaterializedViews()
            assertEquals(1, transfersBetween("Curve", "Amazon").count { !it.isExcluded() }, "spend counted once")
            assertEquals(0, countedBalance("Amazon").compareTo(BigDecimal("12.99")))
            assertCurveNetsToZero()
        }

    @Test
    fun reimportingTheCurveFile_producesOnlyDuplicates() =
        runDbTest {
            val curve =
                stage(
                    "Transaction History 2023-11-19.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "Amazon", "GBP", "12.99"),
                        curveRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                    ),
                )
            applyAll(listOf(curve))

            suspend fun allTransfers(): List<Transfer> =
                repositories.transactionRepository
                    .getTransactionsByDateRange(
                        startDate = Instant.parse("2023-01-01T00:00:00Z"),
                        endDate = Instant.parse("2024-12-31T00:00:00Z"),
                    ).first()
            val afterFirst = allTransfers().size

            // Curve has no stable per-row id (col 0 is a running index), so re-import relies on
            // all-fields dedupe. Re-staging the same content under a new name must import nothing.
            val curveAgain =
                stage(
                    "Transaction History 2024-01-01.csv",
                    curveHeaders,
                    listOf(
                        curveRow("1", "2023-11-19", "Amazon", "GBP", "12.99"),
                        curveRow("2", "2023-11-18", "Mavroni", "EUR", "50.00"),
                    ),
                )
            val second = applyAll(listOf(curveAgain))
            assertEquals(0, second.filesFailed, "re-import must not fail")
            assertEquals(0, second.transfersCreated, "everything is a duplicate on re-import")
            assertEquals(afterFirst, allTransfers().size)
        }
}
