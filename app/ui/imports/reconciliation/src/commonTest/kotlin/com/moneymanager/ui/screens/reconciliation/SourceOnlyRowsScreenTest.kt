@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.reconciliation

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransactionId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.reconciliation.IGNORED_IN_RECONCILIATION
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.ReconciliationCopy
import com.moneymanager.importengineapi.RelationshipMutation
import com.moneymanager.importengineapi.TradeAttributeMutation
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** What the screen offers for rows only in the source: ignoring them, matching them by hand, or copying them to Money Manager. */
class SourceOnlyRowsScreenTest : ReconciliationScreenFixture() {
    @Test
    fun ignoreAllAtTheSectionExcludesEveryMovementBeneathIt() {
        runMoneyManagerComposeUiTest {
            val batches =
                showLegs(
                    listOf(leg(11, wallet.accountId, "7", t0, trade = true), leg(12, wallet.accountId, "8", t0 + 1.hours, trade = true)),
                    // ADA is known on the linked account, so the default hide-unknown-assets filter keeps both rows.
                    listOf(leg(20, binance, "1", t0 + 30.days)),
                )
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Only in Koinly (2)")) }

            onAllNodesWithText("Ignore all (2)")[0].performScrollTo().performClick()
            // A bulk run is a background task, so wait for its writes.
            waitUntil(timeoutMillis = 10_000) { batches.size >= 2 }

            assertEquals(
                listOf(11L, 12L).map {
                    TradeAttributeMutation.Set(TradeId(it), AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID), IGNORED_IN_RECONCILIATION)
                },
                batches.flatMap { it.tradeAttributeMutations },
            )
        }
    }

    @Test
    fun ignoringASourceOnlyTradeExcludesIt() {
        runMoneyManagerComposeUiTest {
            val batches = showLegs(listOf(leg(11, wallet.accountId, "7", t0, trade = true)), listOf(leg(20, binance, "5", t0)))
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Only in Koinly (1)")) }
            onNodeWithText("Only in Koinly (1)").assertIsDisplayed()
            expandAll()

            clickText("Ignore")
            onAllNodesWithText("Ignoring failed", substring = true).assertCountEquals(0)

            assertEquals(
                listOf(
                    TradeAttributeMutation.Set(TradeId(11), AttributeTypeId(WellKnownIds.EXCLUDED_ATTR_TYPE_ID), IGNORED_IN_RECONCILIATION),
                ),
                batches.single().tradeAttributeMutations,
            )
        }
    }

    @Test
    fun thePickerCopiesASourceOnlyTradeToTheLinkedAccountAndMatchesIt() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val engine =
                importEngine { batch ->
                    batches += batch
                    ImportResult(copiedTransactionIds = batch.reconciliationCopies.map { TradeId(77) })
                }
            showLegsWith(
                engine,
                listOf(
                    leg(30, wallet.accountId, "-5", t0, trade = true),
                    leg(30, wallet.accountId, "2", t0, trade = true).copy(amount = Money.fromDisplayValue(BigDecimal("2"), eth)),
                ),
                listOf(leg(40, binance, "1", t0 + 1.hours)),
            )
            expandAll()

            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Select matching transactions…")) }
            onAllNodesWithText("Select matching transactions…")[0].performClick()
            waitForIdle()
            onNodeWithTag(PICKER_COPY_TAG).performClick()
            waitForIdle()

            // The engine books the copy from the source's own trade, on the account its wallet is linked to (#1475).
            assertEquals(
                listOf<TransactionId>(TradeId(30)),
                batches
                    .single {
                        it.reconciliationCopies.isNotEmpty()
                    }.reconciliationCopies
                    .map { it.shadow },
            )
            assertEquals(
                listOf(TradeId(30), TradeId(77)),
                batches
                    .last()
                    .relationshipMutations
                    .filterIsInstance<RelationshipMutation.Create>()
                    .single()
                    .members
                    .map { it.transactionId },
            )
        }
    }

    @Test
    fun thePickerAsksWhereACopyGoesOnAnAccountNoLinkDecides() {
        runMoneyManagerComposeUiTest {
            val batches = showLegs(listOf(leg(10, wallet.accountId, "-5", t0)), listOf(leg(40, binance, "1", t0 + 1.hours)))
            expandAll()

            clickText("Select matching transactions…")

            // Account 999 is no wallet and no link decides it, so the person chooses where the copy goes first.
            onNodeWithTag(PICKER_COPY_TAG).assertIsNotEnabled()
            onNodeWithTag(COPY_ACCOUNT_CHOOSER_TAG).assertExists()
            onNodeWithText("Create new account").assertExists()
            assertEquals(emptyList(), batches)
        }
    }

    @Test
    fun thePickerCopiesToTheAccountChosenForTheSideNoLinkDecides() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val engine =
                importEngine { batch ->
                    batches += batch
                    ImportResult(copiedTransactionIds = batch.reconciliationCopies.map { TransferId(88) })
                }
            showLegsWith(engine, listOf(leg(10, wallet.accountId, "-5", t0)), listOf(leg(40, binance, "1", t0 + 30.days)))
            expandAll()
            clickText("Select matching transactions…")

            chooseBank()
            onNodeWithTag(PICKER_COPY_TAG).performClick()
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { batches.any { it.reconciliationCopies.isNotEmpty() } }

            assertEquals(
                listOf(ReconciliationCopy(TransferId(10), mapOf(AccountId(999) to bank))),
                batches.single { it.reconciliationCopies.isNotEmpty() }.reconciliationCopies,
            )
        }
    }

    @Test
    fun copyAllConfirmsWhatItBooksThenCopiesEveryRowBeneathIt() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val engine =
                importEngine { batch ->
                    batches += batch
                    ImportResult(copiedTransactionIds = List(batch.reconciliationCopies.size) { TradeId(70L + it) })
                }
            showLegsWith(
                engine,
                listOf(
                    leg(30, wallet.accountId, "-5", t0, trade = true),
                    leg(30, wallet.accountId, "2", t0, trade = true).copy(amount = Money.fromDisplayValue(BigDecimal("2"), eth)),
                    leg(31, wallet.accountId, "-6", t0 + 1.hours, trade = true),
                    leg(31, wallet.accountId, "3", t0 + 1.hours, trade = true).copy(amount = Money.fromDisplayValue(BigDecimal("3"), eth)),
                ),
                listOf(leg(40, binance, "1", t0 + 30.days)),
            )
            // The ETH legs are hidden (an asset the linked account never saw), but each trade is copied whole.
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Only in Koinly (2)")) }

            onAllNodesWithText("Copy all to Money Manager (2)")[0].performScrollTo().performClick()
            waitForIdle()
            // Nothing is written until the person confirms what the dialog says it will book.
            onNodeWithText("Book 2 Koinly rows", substring = true).assertExists()
            assertTrue(batches.none { it.reconciliationCopies.isNotEmpty() })
            onNodeWithText("Copy 2").performClick()
            // A bulk run is a background task, so wait for its writes.
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { batches.any { it.reconciliationCopies.isNotEmpty() } }

            assertEquals(
                listOf<TransactionId>(TradeId(30), TradeId(31)),
                batches.single { it.reconciliationCopies.isNotEmpty() }.reconciliationCopies.map { it.shadow },
            )
        }
    }

    @Test
    fun copyAllAsksWhereRowsToAnAccountNoLinkDecidesGo() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val engine =
                importEngine { batch ->
                    batches += batch
                    ImportResult(copiedTransactionIds = batch.reconciliationCopies.map { TransferId(88) })
                }
            showLegsWith(engine, listOf(leg(10, wallet.accountId, "-5", t0)), listOf(leg(40, binance, "1", t0 + 30.days)))
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Only in Koinly (1)")) }

            onAllNodesWithText("Copy all to Money Manager (1)")[0].performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Choose where these Koinly rows go.").assertExists()
            onNodeWithText("Copy").assertIsNotEnabled()

            chooseBank()
            onNodeWithText("Copy 1").performClick()
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { batches.any { it.reconciliationCopies.isNotEmpty() } }

            assertEquals(
                listOf(ReconciliationCopy(TransferId(10), mapOf(AccountId(999) to bank))),
                batches.single { it.reconciliationCopies.isNotEmpty() }.reconciliationCopies,
            )
        }
    }

    /** Picks the fixture's Bank account in the copy's account chooser. */
    private fun ComposeUiTest.chooseBank() {
        val name = "Bank"
        onNode(hasText("Select...") and hasAnyAncestor(hasTestTag(COPY_ACCOUNT_CHOOSER_TAG))).performClick()
        waitForIdle()
        waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(name, useUnmergedTree = true).performClick()
        waitForIdle()
    }
}
