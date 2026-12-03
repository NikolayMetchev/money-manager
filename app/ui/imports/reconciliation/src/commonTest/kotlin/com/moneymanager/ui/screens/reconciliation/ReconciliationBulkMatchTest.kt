@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.reconciliation

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.RelationshipMember
import com.moneymanager.domain.model.RelationshipRole
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.reconciliation.ReconciliationFocus
import com.moneymanager.domain.model.reconciliation.reconciliationMonth
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.RelationshipMutation
import com.moneymanager.ui.foundation.ReconciliationFocusState
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

internal class ReconciliationBulkMatchTest : ReconciliationMatchFixture() {
    @Test
    fun acceptingANearMatchStoresItAsAMatch() {
        runMoneyManagerComposeUiTest {
            val batches = showLegs(listOf(leg(10, wallet.accountId, "5", t0)), listOf(leg(20, binance, "5", t0 + 1.hours)))
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Near matches (1)")) }
            onNodeWithText("Near matches (1)").assertIsDisplayed()
            expandAll()

            clickText("Accept")

            assertEquals(
                listOf(
                    RelationshipMutation.Create(
                        RelationshipTypeId(WellKnownIds.RECONCILIATION_MATCH_RELATIONSHIP_TYPE_ID),
                        listOf(
                            RelationshipMember(TransferId(10), RelationshipRole.MEMBER),
                            RelationshipMember(TransferId(20), RelationshipRole.MEMBER),
                        ),
                        Source.Manual,
                        pinObservations = true,
                    ),
                ),
                batches.single().relationshipMutations,
            )
        }
    }

    @Test
    fun aFocusRequestOpensTheWalletAndMonthItNamesAndIsConsumed() {
        runMoneyManagerComposeUiTest {
            val focus = ReconciliationFocusState()
            focus.request = ReconciliationFocus(koinly.name, wallet.accountId, reconciliationMonth(t0), 10)

            // A real leg of the same asset, far away, so the source's movement is not hidden as an asset Money Manager never saw.
            showLegs(listOf(leg(10, wallet.accountId, "5", t0)), listOf(leg(20, binance, "9", t0 + 100.days)), focus = focus)

            // Nothing was expanded by hand, yet the movement is in view.
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("leg 10", substring = true)) }
            onNodeWithText("leg 10", substring = true).assertIsDisplayed()
            assertEquals(null, focus.request)
        }
    }

    @Test
    fun aFocusRequestOnASettledMovementOpensTheMatchedTab() {
        runMoneyManagerComposeUiTest {
            val focus = ReconciliationFocusState()
            focus.request = ReconciliationFocus(koinly.name, wallet.accountId, reconciliationMonth(t0), 10)

            showLegs(listOf(leg(10, wallet.accountId, "5", t0)), listOf(leg(20, binance, "5", t0)), focus = focus)

            onNodeWithText("leg 10", substring = true).assertIsDisplayed()
            onNodeWithTag(HIGHLIGHTED_TAG).assertIsDisplayed()
            assertEquals(null, focus.request)
        }
    }

    @Test
    fun aFocusRequestScrollsToTheMovementFarDownTheList() {
        runMoneyManagerComposeUiTest {
            val focus = ReconciliationFocusState()
            val sourceLegs = (10L..59L).map { leg(it, wallet.accountId, it.toString(), t0 + it.hours) }
            focus.request = ReconciliationFocus(koinly.name, wallet.accountId, reconciliationMonth(t0), 35)

            showLegs(sourceLegs, listOf(leg(900, binance, "9999", t0 + 100.days)), focus = focus)
            // The comparison runs off the UI thread, which waitForIdle doesn't wait for: wait for the scroll to land.
            waitUntil(timeoutMillis = 10_000) {
                focus.request == null && onAllNodesWithText("leg 35", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            waitForIdle()

            // Fifty rows are open, and the one asked for is marked and in the middle of the screen.
            onNodeWithText("leg 35", substring = true).assertIsDisplayed()
            val row = onNodeWithTag(HIGHLIGHTED_TAG).fetchSemanticsNode().boundsInRoot
            val screen = onRoot().fetchSemanticsNode().boundsInRoot
            val offCentre = abs((row.top + row.bottom) / 2 - (screen.top + screen.bottom) / 2)
            assertTrue(offCentre < screen.height / 4, "the row is $offCentre px from the middle of a ${screen.height} px screen")
        }
    }

    @Test
    fun acceptAllAtEveryLevelStoresEveryNearMatchBeneathItInOneBatch() {
        runMoneyManagerComposeUiTest {
            val batches =
                showLegs(
                    listOf(leg(10, wallet.accountId, "5", t0), leg(11, wallet.accountId, "6", t0 + 1.hours)),
                    listOf(leg(20, binance, "5", t0 + 1.hours), leg(21, binance, "6", t0 + 2.hours)),
                )
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Near matches (2)")) }
            expandAll()
            // The month header's button sits in the same row, so it is composed once the month is revealed.
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("2024-01 (2)", substring = true)) }
            val buttons = onAllNodesWithText("Accept all (2)")
            buttons[buttons.fetchSemanticsNodes().size - 1].performClick()
            // A bulk run is a background task, so wait for its writes.
            waitUntil(timeoutMillis = 10_000) { batches.isNotEmpty() }

            val create = batches.single().relationshipMutations.filterIsInstance<RelationshipMutation.Create>()
            assertEquals(listOf(listOf(match(10), match(20)), listOf(match(11), match(21))), create.map { it.members })
        }
    }

    @Test
    fun acceptAllOnTheNearSectionStoresOnlyTheNearMatchesItLists() {
        runMoneyManagerComposeUiTest {
            // 10↔20 agree to the second (exact, listed under Matched), 11↔21 are an hour apart (near).
            val batches =
                showLegs(
                    listOf(leg(10, wallet.accountId, "5", t0), leg(11, wallet.accountId, "6", t0 + 1.hours)),
                    listOf(leg(20, binance, "5", t0), leg(21, binance, "6", t0 + 2.hours)),
                )
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Near matches (1)")) }

            onAllNodesWithText("Accept all (1)")[0].performClick()
            // A bulk run is a background task, so wait for its writes.
            waitUntil(timeoutMillis = 10_000) { batches.isNotEmpty() }

            val create = batches.single().relationshipMutations.filterIsInstance<RelationshipMutation.Create>()
            assertEquals(setOf(listOf(match(11), match(21))), create.map { it.members }.toSet())
        }
    }

    @Test
    fun acceptAllReloadsLegsOnlyAfterTheLastChunk() {
        runMoneyManagerComposeUiTest {
            val secondChunkStarted = CompletableDeferred<Unit>()
            val finishSecondChunk = CompletableDeferred<Unit>()
            var chunks = 0
            val engine =
                importEngine {
                    if (++chunks == 2) {
                        secondChunkStarted.complete(Unit)
                        finishSecondChunk.await()
                    }
                    ImportResult()
                }
            val loads = MutableStateFlow(0)
            showLegsWith(
                engine,
                List(51) { leg(100L + it, wallet.accountId, "${it + 1}", t0) },
                List(51) { leg(200L + it, binance, "${it + 1}", t0 + 1.hours) },
                onLoadLegs = { loads.value++ },
            )
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Near matches (51)")) }
            val initialLoads = loads.value

            try {
                onAllNodesWithText("Accept all (51)")[0].performClick()
                waitUntil(timeoutMillis = 10_000) { secondChunkStarted.isCompleted }
                waitForIdle()
                assertEquals(initialLoads, loads.value)
                onNodeWithText("Accepting matches").assertIsDisplayed()
                onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(50f / 51, 0f..1f))).assertIsDisplayed()
            } finally {
                finishSecondChunk.complete(Unit)
            }

            waitUntil(timeoutMillis = 10_000) { loads.value >= initialLoads + 2 }
            waitForIdle()
            assertEquals(initialLoads + 2, loads.value)
            onNodeWithText("Accepting matches").assertDoesNotExist()
        }
    }

    @Test
    fun theMatchedTabOffersAcceptAllForAutoMatchedRows() {
        runMoneyManagerComposeUiTest {
            val batches = showLegs(listOf(leg(10, wallet.accountId, "5", t0)), listOf(leg(20, binance, "5", t0)))
            clickText("Matched")

            onAllNodesWithText("Accept all (1)")[0].performClick()
            // A bulk run is a background task, so wait for its writes.
            waitUntil(timeoutMillis = 10_000) { batches.isNotEmpty() }

            assertEquals(
                listOf(listOf(match(10), match(20))),
                batches
                    .single()
                    .relationshipMutations
                    .filterIsInstance<RelationshipMutation.Create>()
                    .map { it.members },
            )
        }
    }

    @Test
    fun theNearMatchesAcceptAllOffersOnlyTheNearMatchesItLists() {
        runMoneyManagerComposeUiTest {
            // An exact pair is settled: it is listed under Matched, not here, so this section offers nothing.
            showLegs(listOf(leg(10, wallet.accountId, "5", t0)), listOf(leg(20, binance, "5", t0)))

            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) {
                reveal(hasText("Near matches (0)")) ||
                    onAllNodesWithText("Near matches (0)", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("Near matches (0)", useUnmergedTree = true).assertExists()
            onAllNodesWithText("Accept all").assertCountEquals(0)
        }
    }

    @Test
    fun theBulkButtonsAreDisabledWhileABulkRunIsInProgress() {
        runMoneyManagerComposeUiTest {
            val gate = CompletableDeferred<Unit>()
            val batches = mutableListOf<ImportBatch>()
            val engine =
                importEngine { batch ->
                    gate.await()
                    batches += batch
                    ImportResult()
                }
            showLegsWith(engine, listOf(leg(10, wallet.accountId, "5", t0)), listOf(leg(20, binance, "5", t0 + 1.hours)))
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Near matches (1)")) }

            onAllNodesWithText("Accept all (1)")[0].performClick()
            waitForIdle()

            onAllNodesWithText("Accept all (1)")[0].assertIsNotEnabled()
            gate.complete(Unit)
            waitUntil(timeoutMillis = 10_000) { batches.isNotEmpty() }
        }
    }
}
