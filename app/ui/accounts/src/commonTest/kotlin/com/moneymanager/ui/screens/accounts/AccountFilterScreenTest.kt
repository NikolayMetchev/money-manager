@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountBalance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalStartupProbe
import com.moneymanager.ui.foundation.StartupMilestone
import com.moneymanager.ui.foundation.StartupProbe
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

internal class AccountFilterScreenTest : AccountsScreenFixture() {
    @Test
    fun accountsScreen_displaysMultipleAccounts() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val accounts =
                listOf(
                    Account(
                        id = AccountId(1L),
                        name = "Account 1",
                        openingDate = now,
                    ),
                    Account(
                        id = AccountId(2L),
                        name = "Account 2",
                        openingDate = now,
                    ),
                    Account(
                        id = AccountId(3L),
                        name = "Account 3",
                        openingDate = now,
                    ),
                )
            val repository = createAccountRepository(accounts)

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // Then - all accounts should be visible
            onNodeWithText("Account 1").assertIsDisplayed()
            onNodeWithText("Account 2").assertIsDisplayed()
            onNodeWithText("Account 3").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_displaysNameSearchField_whenAccountsExist() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val accounts =
                listOf(
                    Account(id = AccountId(1L), name = "Checking Account", openingDate = now),
                )
            val repository = createAccountRepository(accounts)

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // Then - the name search field should be present
            onNodeWithText("Search accounts").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_nameFilter_hidesNonMatchingAccounts() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val accounts =
                listOf(
                    Account(id = AccountId(1L), name = "Checking Account", openingDate = now),
                    Account(id = AccountId(2L), name = "Savings Account", openingDate = now),
                    Account(id = AccountId(3L), name = "Crypto Wallet", openingDate = now),
                )
            val repository = createAccountRepository(accounts)

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // Type a filter that matches only accounts containing "account" (case-insensitive)
            onNodeWithText("Search accounts").performTextInput("account")

            // Then - only matching accounts are visible; "Crypto Wallet" is hidden
            onNodeWithText("Checking Account").assertIsDisplayed()
            onNodeWithText("Savings Account").assertIsDisplayed()
            onNodeWithText("Crypto Wallet").assertDoesNotExist()
        }
    }

    @Test
    fun accountsScreen_nameFilter_isCaseInsensitive() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val accounts =
                listOf(
                    Account(id = AccountId(1L), name = "My Checking", openingDate = now),
                    Account(id = AccountId(2L), name = "My Savings", openingDate = now),
                )
            val repository = createAccountRepository(accounts)

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // Type in all-caps — should still match both accounts
            onNodeWithText("Search accounts").performTextInput("MY")

            // Then - both accounts match "MY" case-insensitively
            onNodeWithText("My Checking").assertIsDisplayed()
            onNodeWithText("My Savings").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_nameFilter_showsEmptyMessage_whenNoMatch() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val accounts =
                listOf(
                    Account(id = AccountId(1L), name = "Checking Account", openingDate = now),
                )
            val repository = createAccountRepository(accounts)

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            onNodeWithText("Search accounts").performTextInput("zzznomatch")

            // Then - empty-filter message is shown
            onNodeWithText("No accounts match the current filters.").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_accountWithOnlyExcludedTransactions_saysTheyAreHidden() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val placeholder = Account(id = AccountId(1L), name = "Curve card 6002", openingDate = now)
            val unused = Account(id = AccountId(2L), name = "Unused", openingDate = now)

            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = createAccountRepository(listOf(placeholder, unused)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        // The placeholder's transactions are all excluded, so it has no balance.
                        transactionRepository = createTransactionRepository(withTransactions = setOf(placeholder.id)),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            onNodeWithText("Only hidden transactions").assertIsDisplayed()
            onNodeWithText("No transactions yet").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_assetFilter_isDisplayed_whenAccountsHaveBalances() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val gbp = Currency(id = CurrencyId(1L), code = "GBP", name = "British Pound", scaleFactor = 100)
            val account = Account(id = AccountId(1L), name = "Checking Account", openingDate = now)
            val balances = listOf(AccountBalance(accountId = AccountId(1L), balance = Money(10000L, gbp)))
            val repository = createAccountRepository(listOf(account))

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(balances),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // Then - the asset filter dropdown should be visible
            onNodeWithText("Filter by asset").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_assetFilter_hidesAccountsWithoutSelectedAsset() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val gbp = Currency(id = CurrencyId(1L), code = "GBP", name = "British Pound", scaleFactor = 100)
            val usd = Currency(id = CurrencyId(2L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val gbpAccount = Account(id = AccountId(1L), name = "GBP Checking", openingDate = now)
            val usdAccount = Account(id = AccountId(2L), name = "USD Savings", openingDate = now)
            val balances =
                listOf(
                    AccountBalance(accountId = AccountId(1L), balance = Money(10000L, gbp)),
                    AccountBalance(accountId = AccountId(2L), balance = Money(20000L, usd)),
                )
            val repository = createAccountRepository(listOf(gbpAccount, usdAccount))

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(balances),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // Open the asset filter dropdown and select GBP
            onNodeWithText("Filter by asset").performClick()
            onNodeWithText("GBP — British Pound").performClick()

            // Then - only the GBP account is visible
            onNodeWithText("GBP Checking").assertIsDisplayed()
            onNodeWithText("USD Savings").assertDoesNotExist()
        }
    }

    @Test
    fun accountsScreen_assetFilter_listsOnlySelectedAssetBalances() {
        runMoneyManagerComposeUiTest {
            // Given - one account holding both GBP and USD
            val now = Clock.System.now()
            val gbp = Currency(id = CurrencyId(1L), code = "GBP", name = "British Pound", scaleFactor = 100)
            val usd = Currency(id = CurrencyId(2L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val account = Account(id = AccountId(1L), name = "Multi Currency", openingDate = now)
            val balances =
                listOf(
                    AccountBalance(accountId = AccountId(1L), balance = Money(12345L, gbp)),
                    AccountBalance(accountId = AccountId(1L), balance = Money(67890L, usd)),
                )

            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = createAccountRepository(listOf(account)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(balances),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }
            onAllNodesWithText("678.9", substring = true).assertCountEquals(1)

            // When - filtering by GBP
            onNodeWithText("Filter by asset").performClick()
            onNodeWithText("GBP — British Pound").performClick()

            // Then - the card keeps its GBP balance and drops the USD one
            onNodeWithText("Multi Currency").assertIsDisplayed()
            onAllNodesWithText("123.45", substring = true).assertCountEquals(1)
            onAllNodesWithText("678.9", substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun accountsScreen_assetFilter_search_filtersByCodeCaseInsensitive() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val gbp = Currency(id = CurrencyId(1L), code = "GBP", name = "British Pound", scaleFactor = 100)
            val usd = Currency(id = CurrencyId(2L), code = "USD", name = "US Dollar", scaleFactor = 100)
            val accounts =
                listOf(
                    Account(id = AccountId(1L), name = "GBP Account", openingDate = now),
                    Account(id = AccountId(2L), name = "USD Account", openingDate = now),
                )
            val balances =
                listOf(
                    AccountBalance(accountId = AccountId(1L), balance = Money(10000L, gbp)),
                    AccountBalance(accountId = AccountId(2L), balance = Money(20000L, usd)),
                )
            val repository = createAccountRepository(accounts)

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(balances),
                        personRepository = createPersonRepository(),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // Open the asset filter dropdown and type "gbp" (lowercase) to search
            onNodeWithText("Filter by asset").performClick()
            onNodeWithText("Filter by asset").performTextInput("gbp")

            // Then - only GBP is shown in the dropdown, USD is filtered out
            onNodeWithText("GBP — British Pound").assertIsDisplayed()
            onNodeWithText("USD — US Dollar").assertDoesNotExist()
        }
    }

    @Test
    fun accountsScreen_reportsAccountsReady_andOpensTheProbesAccount() {
        runMoneyManagerComposeUiTest {
            val now = Clock.System.now()
            val checking = Account(id = AccountId(1L), name = "Checking Account", openingDate = now)
            val savings = Account(id = AccountId(2L), name = "Savings Account", openingDate = now)
            val reached = mutableListOf<StartupMilestone>()
            val offered = mutableListOf<List<Account>>()
            val opened = mutableListOf<Account>()
            val probe =
                object : StartupProbe {
                    override fun reached(milestone: StartupMilestone) {
                        reached += milestone
                    }

                    override fun accountToOpen(accounts: List<Account>): Account {
                        offered += accounts
                        return accounts.first { it.name == "Savings Account" }
                    }
                }

            setContent {
                CompositionLocalProvider(LocalStartupProbe provides probe) {
                    ProvideSchemaAwareScope {
                        AccountsScreen(
                            accountRepository = createAccountRepository(listOf(checking, savings)),
                            accountAttributeRepository = createAccountAttributeRepository(),
                            attributeTypeRepository = createAttributeTypeRepository(),
                            categoryRepository = createCategoryRepository(),
                            transactionRepository = createTransactionRepository(),
                            personRepository = createPersonRepository(),
                            personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                            maintenance = createMaintenance(),
                            scrollToAccountId = null,
                            onAccountClick = { opened += it },
                        )
                    }
                }
            }

            waitUntil(timeoutMillis = 5_000) { opened.isNotEmpty() }
            waitForIdle()
            assertEquals(listOf(StartupMilestone.ACCOUNTS_READY), reached)
            assertEquals(setOf(checking, savings), offered.single().toSet())
            assertEquals(listOf(savings), opened)
        }
    }
}
