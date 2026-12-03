@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.reconciliation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.reconciliation.ReconciliationLink
import com.moneymanager.domain.model.reconciliation.ReconciliationSource
import com.moneymanager.domain.model.reconciliation.ShadowAccount
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.importengineapi.ReconciliationLinkMutation
import com.moneymanager.tasks.TaskManager
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.tasks.LocalTaskManager
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class ReconciliationWalletListTest : ReconciliationMatchFixture() {
    @Test
    fun explainsHowToStartWhenThereAreNoSources() {
        runMoneyManagerComposeUiTest {
            setContent {
                provideScreenScopes {
                    ReconciliationScreen(
                        reconciliationRepository = reconciliationRepository(emptyList()),
                        accountRepository = accountRepository(emptyList()),
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                        transactionRepository = transactionRepository,
                        onOpenLeg = {},
                    )
                }
            }

            onNodeWithText("No reconciliation sources yet", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun listsAWalletItCannotLinkWithASuggestion() {
        runMoneyManagerComposeUiTest {
            val wallet = ShadowAccount(AccountId(100), "Koinly · Crypto.com App", "Koinly")
            val accounts =
                listOf(
                    Account(id = AccountId(1), name = "Crypto.com", openingDate = epoch),
                    Account(id = wallet.accountId, name = wallet.name, openingDate = epoch),
                )
            setContent {
                provideScreenScopes {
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

            val heading = "Needs attention: 1 Koinly wallet(s) not linked to an account"
            val suggestion = "Link to suggested account \"Crypto.com\""
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText(heading)) }
            onNodeWithText(heading).assertIsDisplayed()
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText(suggestion)) }
            onNodeWithText(suggestion).assertIsDisplayed()
        }
    }

    @Test
    fun moneyManagerSourceHasDistinctSectionsForTheImportedAndLocalLedgers() {
        runMoneyManagerComposeUiTest {
            val source = ReconciliationSource("Money Manager", listOf("Money Manager"), "Money Manager · ")
            val bank = Account(id = AccountId(1), name = "Checking", openingDate = epoch)
            val wallet = ShadowAccount(AccountId(100), "Money Manager · Checking", source.name)
            val link = ReconciliationLink(wallet.accountId, bank.id)
            val repo =
                reconciliationRepository(listOf(source), listOf(wallet), flowOf(listOf(link))) { ids ->
                    listOf(leg(10, wallet.accountId, "5", t0), leg(20, bank.id, "8", t0)).filter { it.accountId in ids }
                }
            setContent {
                provideScreenScopes {
                    ReconciliationScreen(
                        reconciliationRepository = repo,
                        accountRepository = accountRepository(listOf(bank)),
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                        transactionRepository = transactionRepository,
                        onOpenLeg = {},
                    )
                }
            }

            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Only in imported Money Manager (1)")) }
            assertTrue(reveal(hasText("Only in Money Manager (1)")))
        }
    }

    @Test
    fun tabsShowOnlyWalletsWithOrWithoutASuggestion() {
        runMoneyManagerComposeUiTest {
            val suggested = ShadowAccount(AccountId(100), "Koinly · Santander Savings", "Koinly")
            val unmapped = ShadowAccount(AccountId(101), "Koinly · Hardware Vault", "Koinly")
            val bank = Account(id = AccountId(1), name = "Santander", openingDate = epoch)
            setContent {
                provideScreenScopes {
                    ReconciliationScreen(
                        reconciliationRepository = reconciliationRepository(listOf(koinly), listOf(suggested, unmapped)),
                        accountRepository = accountRepository(listOf(bank)),
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                        transactionRepository = transactionRepository,
                        onOpenLeg = {},
                    )
                }
            }

            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Santander Savings")) }
            onNodeWithText("Link all (1)").assertIsDisplayed()
            onNodeWithText("Hardware Vault").assertDoesNotExist()

            clickText("Without suggestion (1)")
            onNodeWithText("Hardware Vault").assertIsDisplayed()
            onNodeWithText("Santander Savings").assertDoesNotExist()
            onNodeWithText("Link all (1)").assertDoesNotExist()
            onNodeWithText("Create all (1)").assertIsDisplayed()

            clickText("With suggestion (1)")
            onNodeWithText("Santander Savings").assertIsDisplayed()
            onNodeWithText("Hardware Vault").assertDoesNotExist()
        }
    }

    @Test
    fun searchesUnlinkedWalletNamesAndLinkedAccountNames() {
        runMoneyManagerComposeUiTest {
            val cash = ShadowAccount(AccountId(100), "Koinly · Cash wallet", "Koinly")
            val spare = ShadowAccount(AccountId(101), "Koinly · Spare wallet", "Koinly")
            val exchange = ShadowAccount(AccountId(102), "Koinly · Exchange", "Koinly")
            val savings = Account(id = AccountId(1), name = "Savings account", openingDate = epoch)
            setContent {
                provideScreenScopes {
                    ReconciliationScreen(
                        reconciliationRepository =
                            reconciliationRepository(
                                listOf(koinly),
                                listOf(cash, spare, exchange),
                                flowOf(listOf(ReconciliationLink(exchange.accountId, savings.id))),
                            ),
                        accountRepository = accountRepository(listOf(savings)),
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                        transactionRepository = transactionRepository,
                        onOpenLeg = {},
                    )
                }
            }

            val search = onNode(hasSetTextAction() and hasText("Search accounts"))
            search.performTextReplacement(" CASH ")
            onNodeWithText("Cash wallet").assertIsDisplayed()
            onNodeWithText("Spare wallet").assertDoesNotExist()
            onNodeWithText("Create all (1)").assertIsDisplayed()

            search.performTextReplacement("savings")
            onNodeWithText("Savings account", substring = true).assertIsDisplayed()
            onNodeWithText("Cash wallet").assertDoesNotExist()

            search.performTextReplacement("unknown")
            onNodeWithText("No accounts match your search").assertIsDisplayed()

            search.performTextReplacement("")
            onNodeWithText("Needs attention: 2 Koinly wallet(s) not linked to an account").assertIsDisplayed()
        }
    }

    @Test
    fun reusesWalletPlansAfterReopeningTheScreen() {
        runMoneyManagerComposeUiTest {
            val wallet = ShadowAccount(AccountId(100), "Koinly · Santander Savings", "Koinly")
            val bank = Account(id = AccountId(2), name = "Santander", openingDate = epoch)
            val inputs = WalletLinkInputs(koinly, listOf(wallet), emptyList(), listOf(bank), listOf(bank))
            val cache = ReconciliationCache()
            val visible = mutableStateOf(true)
            val reconciliation = reconciliationRepository(listOf(koinly), listOf(wallet))
            val accounts = accountRepository(listOf(bank))
            setContent {
                if (visible.value) {
                    provideScreenScopes {
                        ReconciliationScreen(
                            reconciliationRepository = reconciliation,
                            accountRepository = accounts,
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            transactionRepository = transactionRepository,
                            onOpenLeg = {},
                            cache = cache,
                        )
                    }
                }
            }

            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Link all (1)")) }
            val initial = checkNotNull(cache.getWalletPlans(inputs))
            runOnIdle { visible.value = false }
            waitForIdle()
            runOnIdle { visible.value = true }
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { reveal(hasText("Link all (1)")) }
            assertSame(initial, cache.getWalletPlans(inputs))
        }
    }

    @Test
    fun createAllCreatesAndLinksAnAccountPerWallet() {
        runMoneyManagerComposeUiTest {
            val wallets =
                listOf(
                    ShadowAccount(AccountId(100), "Koinly · Ledger", "Koinly"),
                    // An account already carries this name, so "Create all" leaves it for the user.
                    ShadowAccount(AccountId(101), "Koinly · Binance", "Koinly"),
                )
            val accounts =
                listOf(Account(id = AccountId(1), name = "Binance", openingDate = epoch)) +
                    wallets.map { Account(id = it.accountId, name = it.name, openingDate = epoch) }
            val batches = mutableListOf<ImportBatch>()
            val engine =
                importEngine { batch ->
                    batches += batch
                    ImportResult(createdAccountIds = batch.accountsToCreate.associate { it.key to AccountId(500) })
                }
            // The links flow is static, so the Binance wallet stays unlinked despite its exact match.
            setContent {
                CompositionLocalProvider(
                    LocalImportEngine provides engine,
                    LocalTaskManager provides TaskManager(CoroutineScope(Dispatchers.Default)),
                ) {
                    provideScreenScopes {
                        ReconciliationScreen(
                            reconciliationRepository = reconciliationRepository(listOf(koinly), wallets),
                            accountRepository = accountRepository(accounts),
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            transactionRepository = transactionRepository,
                            onOpenLeg = {},
                        )
                    }
                }
            }

            waitForIdle()
            clickText("Without suggestion (1)")
            onNodeWithText("Create all (1)").performClick()
            waitForIdle()

            val created = batches.flatMap { it.accountsToCreate }
            assertEquals(listOf("Ledger"), created.map { it.name })
            assertEquals(
                listOf(ReconciliationLinkMutation.SetLinks(AccountId(100), setOf(AccountId(500)))),
                batches.last().reconciliationLinkMutations,
            )
        }
    }

    @Test
    fun createNewAccountOpensTheDialogPrefilledWithTheWalletName() {
        runMoneyManagerComposeUiTest {
            val wallet = ShadowAccount(AccountId(100), "Koinly · Ledger", "Koinly")
            setContent {
                provideScreenScopes {
                    ReconciliationScreen(
                        reconciliationRepository = reconciliationRepository(listOf(koinly), listOf(wallet)),
                        accountRepository =
                            accountRepository(
                                listOf(Account(id = wallet.accountId, name = wallet.name, openingDate = epoch)),
                            ),
                        categoryRepository = categoryRepository,
                        personRepository = personRepository,
                        transactionRepository = transactionRepository,
                        onOpenLeg = {},
                    )
                }
            }

            // The wallet plans load off the test clock, so idling doesn't wait for the card.
            waitUntil(timeoutMillis = LOAD_TIMEOUT_MS) { onAllNodesWithText("Create new account").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Create new account").performClick()
            waitForIdle()
            onNodeWithText("Create New Account").assertIsDisplayed()
            onNode(hasSetTextAction() and hasText("Ledger")).assertIsDisplayed()
        }
    }

    @Test
    fun anAutoLinkInterruptedByItsOwnLinkUpdateIsNotReportedAsAFailure() {
        runMoneyManagerComposeUiTest {
            val wallet = ShadowAccount(AccountId(100), "Koinly · Binance", "Koinly")
            val accounts =
                listOf(
                    Account(id = AccountId(1), name = "Binance", openingDate = epoch),
                    Account(id = wallet.accountId, name = wallet.name, openingDate = epoch),
                )
            val links = MutableStateFlow(emptyList<ReconciliationLink>())
            // Like the real engine, the links flow emits the new link before import() has returned.
            val engine =
                importEngine {
                    links.value = listOf(ReconciliationLink(wallet.accountId, AccountId(1)))
                    awaitCancellation()
                }
            setContent {
                CompositionLocalProvider(LocalImportEngine provides engine) {
                    provideScreenScopes {
                        ReconciliationScreen(
                            reconciliationRepository = reconciliationRepository(listOf(koinly), listOf(wallet), links),
                            accountRepository = accountRepository(accounts),
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            transactionRepository = transactionRepository,
                            onOpenLeg = {},
                        )
                    }
                }
            }

            waitForIdle()
            assertEquals(0, onAllNodesWithText("Automatic linking failed", substring = true).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun walletControlsAreDisabledWhileCreateAllRuns() {
        runMoneyManagerComposeUiTest {
            val wallet = ShadowAccount(AccountId(100), "Koinly · Ledger", "Koinly")
            setContent {
                CompositionLocalProvider(LocalImportEngine provides importEngine { awaitCancellation() }) {
                    provideScreenScopes {
                        ReconciliationScreen(
                            reconciliationRepository = reconciliationRepository(listOf(koinly), listOf(wallet)),
                            accountRepository =
                                accountRepository(listOf(Account(id = wallet.accountId, name = wallet.name, openingDate = epoch))),
                            categoryRepository = categoryRepository,
                            personRepository = personRepository,
                            transactionRepository = transactionRepository,
                            onOpenLeg = {},
                        )
                    }
                }
            }

            awaitText("Create all (1)")
            onNodeWithText("Create all (1)").performClick()
            waitForIdle()
            onNodeWithText("Create new account").assertIsNotEnabled()
            onNodeWithText("Create all (1)").assertIsNotEnabled()
        }
    }
}
