package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
internal class TransactionAccountPerspectiveTest : AccountTransactionsScreenFixture() {
    @Test
    fun accountTransactionsScreen_showsDateFilterAndBackButtonWithoutAccountMatrix() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val account = Account(id = AccountId(1L), name = "Primary", openingDate = now)
            val otherAccount = Account(id = AccountId(2L), name = "Other", openingDate = now)
            var backClicked = false

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = account.id,
                        transactionRepository = createTransactionRepository(emptyList()),
                        accountRepository = createAccountRepository(listOf(account, otherAccount)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(emptyList()),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onBack = { backClicked = true },
                    )
                }
            }

            waitUntilExactlyOneExists(hasText("Primary"))
            onAllNodesWithText("Other").assertCountEquals(0)
            onNodeWithContentDescription("Filter transactions by date").performClick()
            onNodeWithText("Transactions from (date)").assertIsDisplayed()
            onNodeWithText("Transactions to (date)").assertIsDisplayed()

            onNodeWithText("← Back").performClick()
            assertTrue(backClicked)
        }
    }

    @Test
    fun accountTransactionCard_flipsAccountDisplay_whenPerspectiveChanges() {
        runMoneyManagerComposeUiTest {
            // Given: Two accounts and a transfer between them
            val now = Clock.System.now()
            val usdCurrency =
                Currency(
                    id = CurrencyId(1L),
                    code = "USD",
                    name = "US Dollar",
                    scaleFactor = 100,
                )

            val checking =
                Account(
                    id = AccountId(1L),
                    name = "Checking",
                    openingDate = now,
                )
            val savings =
                Account(
                    id = AccountId(2L),
                    name = "Savings",
                    openingDate = now,
                )

            val transfer =
                Transfer(
                    id = TransferId(0L),
                    timestamp = now,
                    description = "Transfer to savings",
                    sourceAccountId = checking.id,
                    targetAccountId = savings.id,
                    amount = Money.fromDisplayValue("100", usdCurrency),
                )

            val accountRepository = createAccountRepository(listOf(checking, savings))
            val transactionRepository = createTransactionRepository(listOf(transfer))
            val currencyRepository = createCurrencyRepository(listOf(usdCurrency))
            val categoryRepository = createCategoryRepository()
            val attributeTypeRepository = createAttributeTypeRepository()
            val personRepository = createPersonRepository()
            val personAccountOwnershipRepository = createPersonAccountOwnershipRepository()
            val maintenance = createMaintenance()

            // When: Viewing from Checking account's perspective
            setContent {
                ProvideSchemaAwareScope {
                    var currentAccountId by remember { mutableStateOf(checking.id) }

                    AccountTransactionsScreen(
                        accountId = currentAccountId,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = categoryRepository,
                        currencyRepository = currencyRepository,
                        attributeTypeRepository = attributeTypeRepository,
                        personRepository = personRepository,
                        personAccountOwnershipRepository = personAccountOwnershipRepository,
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = maintenance,
                        onAccountIdChange = { currentAccountId = it },
                        onAssetIdChange = {},
                    )
                }
            }

            // Then: the title shows the selected account and the transaction row shows the other side.
            waitForIdle()

            onAllNodesWithText("Checking").assertCountEquals(1)
            onAllNodesWithText("Savings").assertCountEquals(1)

            onAllNodesWithText("Savings")[0].performClick()

            // Wait for state to update and recomposition to occur
            waitForIdle()
            // Wait a bit more to ensure all state updates have propagated
            mainClock.advanceTimeBy(100)

            onAllNodesWithText("Savings").assertCountEquals(1)
            onAllNodesWithText("Checking").assertCountEquals(1)
        }
    }

    @Test
    fun clickingAccountInTransaction_switchesPerspective() {
        runMoneyManagerComposeUiTest {
            // Given: Two accounts with a transfer between them
            val now = Clock.System.now()
            val usdCurrency =
                Currency(
                    id = CurrencyId(1L),
                    code = "USD",
                    name = "US Dollar",
                    scaleFactor = 100,
                )

            val checking =
                Account(
                    id = AccountId(1L),
                    name = "Checking",
                    openingDate = now,
                )
            val savings =
                Account(
                    id = AccountId(2L),
                    name = "Savings",
                    openingDate = now,
                )

            val transfer =
                Transfer(
                    id = TransferId(0L),
                    timestamp = now,
                    description = "Transfer to savings",
                    sourceAccountId = checking.id,
                    targetAccountId = savings.id,
                    amount = Money.fromDisplayValue("100", usdCurrency),
                )

            val accountRepository = createAccountRepository(listOf(checking, savings))
            val transactionRepository = createTransactionRepository(listOf(transfer))
            val currencyRepository = createCurrencyRepository(listOf(usdCurrency))
            val categoryRepository = createCategoryRepository()
            val attributeTypeRepository = createAttributeTypeRepository()
            val personRepository = createPersonRepository()
            val personAccountOwnershipRepository = createPersonAccountOwnershipRepository()
            val maintenance = createMaintenance()

            setContent {
                ProvideSchemaAwareScope {
                    var currentAccountId by remember { mutableStateOf(checking.id) }

                    AccountTransactionsScreen(
                        accountId = currentAccountId,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = categoryRepository,
                        currencyRepository = currencyRepository,
                        attributeTypeRepository = attributeTypeRepository,
                        personRepository = personRepository,
                        personAccountOwnershipRepository = personAccountOwnershipRepository,
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = maintenance,
                        onAccountIdChange = { currentAccountId = it },
                        onAssetIdChange = {},
                    )
                }
            }

            waitForIdle()

            val savingsNodesBeforeClick = onAllNodesWithText("Savings")
            savingsNodesBeforeClick.assertCountEquals(1)

            savingsNodesBeforeClick[0].performClick()

            waitForIdle()
            mainClock.advanceTimeBy(200)

            onAllNodesWithText("Savings").assertCountEquals(1)

            onAllNodesWithText("Checking").assertCountEquals(1)
        }
    }

    @Test
    fun clickingAccountInTransaction_passesTransferIdSoTheOtherAccountScrollsToIt() {
        runMoneyManagerComposeUiTest {
            // Given: two accounts with a transfer between them
            val now = Clock.System.now()
            val usdCurrency = Currency(id = CurrencyId(1L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val checking = Account(id = AccountId(1L), name = "Checking", openingDate = now)
            val savings = Account(id = AccountId(2L), name = "Savings", openingDate = now)
            val transfer =
                Transfer(
                    id = TransferId(42L),
                    timestamp = now,
                    description = "Transfer to savings",
                    sourceAccountId = checking.id,
                    targetAccountId = savings.id,
                    amount = Money.fromDisplayValue("100", usdCurrency),
                )

            val accountRepository = createAccountRepository(listOf(checking, savings))
            val transactionRepository = createTransactionRepository(listOf(transfer))

            // Capture the navigation callback args the way MoneyManagerApp wires them into the route.
            var clickedAccountId: AccountId? = null
            var clickedTransferId: TransferId? = null

            setContent {
                ProvideSchemaAwareScope {
                    AccountTransactionsScreen(
                        accountId = checking.id,
                        transactionRepository = transactionRepository,
                        accountRepository = accountRepository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        categoryRepository = createCategoryRepository(),
                        currencyRepository = createCurrencyRepository(listOf(usdCurrency)),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        exchangeOrderRepository = createExchangeOrderRepository(),
                        maintenance = createMaintenance(),
                        onAccountClick = { accountId, _, _, transferId ->
                            clickedAccountId = accountId
                            clickedTransferId = transferId
                        },
                    )
                }
            }

            waitForIdle()

            // When: clicking the other account ("Savings") in the transaction row.
            onAllNodesWithText("Savings")[0].performClick()
            waitForIdle()

            // Then: navigation targets the other account AND carries this transfer's id, so the destination
            // screen scrolls to the same transfer instead of landing on the first page.
            assertEquals(savings.id, clickedAccountId)
            assertEquals(transfer.id, clickedTransferId)
        }
    }
}
