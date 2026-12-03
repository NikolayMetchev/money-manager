@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.RelationshipId
import com.moneymanager.domain.model.TradeId
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.reconciliation.ReconciliationLeg
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.ReconciliationLinkMutation
import com.moneymanager.importengineapi.RelationshipMutation
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

internal class ReconciliationLinkPickerTest : ReconciliationMatchFixture() {
    @Test
    fun showsUnlinkedEntriesAndLinksOnlyUnambiguousSuggestions() {
        runMoneyManagerComposeUiTest {
            val bank = ShadowAccount(AccountId(101), "Koinly · Santander Savings", "Koinly")
            val first = ShadowAccount(AccountId(102), "Koinly · Coinbase One", "Koinly")
            val second = ShadowAccount(AccountId(103), "Koinly · Coinbase Two", "Koinly")
            val linked = MutableStateFlow(listOf(ReconciliationLink(wallet.accountId, binance)))
            val proposed = ReconciliationLinkMutation.SetLinks(bank.accountId, setOf(AccountId(2)))
            val batches = mutableListOf<ImportBatch>()
            val gate = CompletableDeferred<Unit>()
            val engine =
                importEngine { batch ->
                    batches += batch
                    gate.await()
                    linked.value += ReconciliationLink(bank.accountId, AccountId(2))
                    ImportResult()
                }
            val repo =
                reconciliationRepository(listOf(koinly), listOf(wallet, bank, first, second), linked) { ids ->
                    listOf(leg(10, wallet.accountId, "5", t0), leg(11, bank.accountId, "6", t0), leg(20, binance, "8", t0))
                        .filter { it.accountId in ids }
                }
            val accounts =
                listOf(
                    Account(id = binance, name = "Binance", openingDate = epoch),
                    Account(id = AccountId(2), name = "Santander", openingDate = epoch),
                    Account(id = AccountId(3), name = "Coinbase", openingDate = epoch),
                )
            setContent {
                provideScreenScopes {
                    CompositionLocalProvider(LocalImportEngine provides engine) {
                        ReconciliationScreen(
                            reconciliationRepository = repo,
                            accountRepository = accountRepository(accounts),
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            transactionRepository = transactionRepository,
                            onOpenLeg = {},
                        )
                    }
                }
            }

            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Unlinked accounts (1)")) }
            assertTrue(reveal(hasText("Linked accounts")))
            assertTrue(reveal(hasText("Only in Koinly (1)")))
            clickText("Unlinked accounts (1)")
            assertTrue(reveal(hasText("▸ Santander Savings (1)")))
            assertTrue(!reveal(hasText("Only in Koinly (1)")))
            clickText("Link all (1)")
            onNodeWithText("Linking suggested accounts").assertIsDisplayed()
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { batches.isNotEmpty() }
            assertEquals(listOf(proposed), batches.single().reconciliationLinkMutations)
            gate.complete(Unit)
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Unlinked accounts (0)")) }
        }
    }

    @Test
    fun thePickerOffersOnlyUnclaimedLegsAndStoresTheSelection() {
        runMoneyManagerComposeUiTest {
            val batches =
                showLegs(
                    listOf(leg(10, wallet.accountId, "5", t0), leg(11, wallet.accountId, "7", t0 + 2.days, trade = true)),
                    listOf(leg(20, binance, "5", t0 + 1.hours), leg(21, binance, "6.9", t0 + 2.days + 1.hours)),
                )
            expandAll()

            clickText("Select matching transactions…")
            // Leg 20 is the near match for leg 10, so it's listed but can't be picked.
            val picker = onNodeWithTag(PICKER_CANDIDATES_TAG)
            picker.performScrollToNode(isToggleable() and hasText("leg 20", substring = true))
            onNode(isToggleable() and hasText("leg 20", substring = true)).assertIsNotEnabled()
            onNodeWithText("Near match for", substring = true).assertExists()
            picker.performScrollToNode(isToggleable() and hasText("leg 21", substring = true))
            onNode(isToggleable() and hasText("leg 21", substring = true)).performClick()
            awaitText("Match (1)")
            onNodeWithText("Match (1)").performClick()
            waitForIdle()

            assertEquals(
                listOf(TradeId(11), TransferId(21)),
                batches
                    .single()
                    .relationshipMutations
                    .filterIsInstance<RelationshipMutation.Create>()
                    .single()
                    .members
                    .map { it.transactionId },
            )
        }
    }

    @Test
    fun thePickerBooksTheMissingFeeAndMatchesItWithTheSelection() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val engine =
                importEngine { batch ->
                    batches += batch
                    ImportResult(createdTransferIds = batch.transfers.mapNotNull { it.rowKey }.associateWith { TransferId(99) })
                }
            showLegsWith(
                engine,
                listOf(leg(10, wallet.accountId, "-5", t0)),
                listOf(leg(21, binance, "-4.7", t0 + 1.hours)),
            )
            expandAll()

            clickText("Select matching transactions…")
            val picker = onNodeWithTag(PICKER_CANDIDATES_TAG)
            onNodeWithText("Add missing fee", substring = true).assertDoesNotExist()
            picker.performScrollToNode(isToggleable() and hasText("leg 21", substring = true))
            onNode(isToggleable() and hasText("leg 21", substring = true)).performClick()
            waitForIdle()
            onNodeWithText("Add missing fee", substring = true).performClick()
            waitForIdle()

            val fee = batches.first().transfers.single()
            assertEquals(Money.fromDisplayValue(BigDecimal("0.3"), ada), fee.amount)
            assertEquals(AccountRef.Existing(binance), fee.fromAccount)
            assertEquals(
                listOf(TransferId(10), TransferId(21), TransferId(99)),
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
    fun thePickerLinksTheSourceMovementAndAMatchedCandidate() {
        runMoneyManagerComposeUiTest {
            val opened = mutableListOf<ReconciliationLeg>()
            val openedSources = mutableListOf<ReconciliationLeg>()
            showLegs(
                listOf(leg(10, wallet.accountId, "5", t0), leg(11, wallet.accountId, "6.9", t0 + 1.hours)),
                listOf(leg(21, binance, "6.9", t0 + 1.hours)),
                opened,
                openedSources,
            )
            expandAll()

            clickText("Select matching transactions…")
            val picker = onNodeWithTag(PICKER_CANDIDATES_TAG)
            val asset = leg(21, binance, "6.9", t0).amount.asset.id
            val movementKey = "10-${wallet.accountId.id}-$asset"
            val candidateKey = "21-${binance.id}-$asset"
            onNodeWithTag("$PICKER_OPEN_SOURCE_TAG-$movementKey").performClick()
            onNodeWithTag("$PICKER_OPEN_TRANSACTION_TAG-$movementKey").performClick()
            picker.performScrollToNode(hasTestTag("$PICKER_OPEN_SOURCE_TAG-$candidateKey"))
            onNodeWithTag("$PICKER_OPEN_SOURCE_TAG-$candidateKey").performClick()
            onNodeWithTag("$PICKER_OPEN_TRANSACTION_TAG-$candidateKey").performClick()
            waitForIdle()

            assertEquals(listOf(10L, 21L), openedSources.map { it.transactionId })
            assertEquals(listOf(10L, 21L), opened.map { it.transactionId })
            // The picker stays open in its state, so back from the followed link finds it as it was left.
            onNodeWithText("Select matching transactions").assertExists()
        }
    }

    @Test
    fun aStoredMatchCanBeUnmatched() {
        runMoneyManagerComposeUiTest {
            val batches =
                showLegs(
                    listOf(leg(10, wallet.accountId, "5", t0, matchIds = setOf(42))),
                    listOf(leg(20, binance, "4.8", t0 + 3.days, matchIds = setOf(42))),
                )
            clickText("Matched")
            expandAll()

            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Matched by hand")) }
            onNodeWithText("Matched by hand").assertIsDisplayed()
            clickText("Unmatch")

            assertEquals(listOf(RelationshipMutation.Delete(RelationshipId(42))), batches.single().relationshipMutations)
        }
    }

    @Test
    fun matchedAcceptAllStoresOnlyTheNotAcceptedMatchesOnScreen() {
        runMoneyManagerComposeUiTest {
            // 10↔20 agree to the second and are not stored yet; 30↔40 are already accepted (stored as match 42).
            val batches =
                showLegs(
                    listOf(leg(10, wallet.accountId, "5", t0), leg(30, wallet.accountId, "7", t0 + 5.days, matchIds = setOf(42))),
                    listOf(leg(20, binance, "5", t0), leg(40, binance, "7", t0 + 5.days, matchIds = setOf(42))),
                )
            clickText("Matched")

            onNodeWithText("Accepted (1)").assertExists()
            onNodeWithText("Not accepted (1)").assertExists()
            onAllNodesWithText("Accept all (1)")[0].performClick()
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
    fun linksAWalletToAnAccountAnotherWalletAlreadyMirrors() {
        runMoneyManagerComposeUiTest {
            val coinbase = ShadowAccount(AccountId(100), "Koinly · Coinbase", "Koinly")
            val pro = ShadowAccount(AccountId(101), "Koinly · Coinbase Pro", "Koinly")
            val accounts =
                listOf(Account(id = AccountId(1), name = "Coinbase", openingDate = epoch)) +
                    listOf(coinbase, pro).map { Account(id = it.accountId, name = it.name, openingDate = epoch) }
            val batches = mutableListOf<ImportBatch>()
            setContent {
                provideScreenScopes {
                    CompositionLocalProvider(
                        LocalImportEngine provides
                            importEngine { batch ->
                                ImportResult().also { batches += batch }
                            },
                    ) {
                        ReconciliationScreen(
                            reconciliationRepository =
                                reconciliationRepository(
                                    listOf(koinly),
                                    listOf(coinbase, pro),
                                    links = flowOf(listOf(ReconciliationLink(coinbase.accountId, AccountId(1)))),
                                ),
                            accountRepository = accountRepository(accounts),
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            transactionRepository = transactionRepository,
                            onOpenLeg = {},
                        )
                    }
                }
            }

            awaitText("Select...")
            onNodeWithText("Select...").performClick()
            waitForIdle()
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) {
                onAllNodesWithText("Coinbase", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("Coinbase", useUnmergedTree = true).performClick()
            waitForIdle()

            waitUntil(timeoutMillis = 10_000) { batches.any { it.reconciliationLinkMutations.isNotEmpty() } }
            assertEquals(
                listOf(ReconciliationLinkMutation.SetLinks(pro.accountId, setOf(AccountId(1)))),
                batches.flatMap { it.reconciliationLinkMutations },
            )
        }
    }

    @Test
    fun showsARefusedLinkOnTheWalletItWasFor() {
        runMoneyManagerComposeUiTest {
            val wallet = ShadowAccount(AccountId(100), "Koinly · Ledger", "Koinly")
            val accounts =
                listOf(
                    Account(id = AccountId(1), name = "Cold storage", openingDate = epoch),
                    Account(id = wallet.accountId, name = wallet.name, openingDate = epoch),
                )
            val engine =
                importEngine { batch ->
                    require(batch.reconciliationLinkMutations.isEmpty()) { "refused" }
                    ImportResult()
                }
            setContent {
                provideScreenScopes {
                    CompositionLocalProvider(LocalImportEngine provides engine) {
                        ReconciliationScreen(
                            reconciliationRepository = reconciliationRepository(listOf(koinly), listOf(wallet)),
                            accountRepository = accountRepository(accounts),
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            transactionRepository = transactionRepository,
                            onOpenLeg = {},
                        )
                    }
                }
            }

            awaitText("Select...")
            onNodeWithText("Select...").performClick()
            waitForIdle()
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) {
                onAllNodesWithText("Cold storage", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("Cold storage", useUnmergedTree = true).performClick()

            waitUntil(
                timeoutMillis = 10_000,
            ) { onAllNodes(hasTestTag("link-error"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Linking failed: refused", useUnmergedTree = true).assertIsDisplayed()
        }
    }
}
