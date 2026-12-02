@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountAttribute
import com.moneymanager.domain.model.AccountBalance
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.PageWithTargetIndex
import com.moneymanager.domain.model.PagingInfo
import com.moneymanager.domain.model.PagingResult
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.repository.write.AccountAttributeWriteRepository
import com.moneymanager.domain.repository.write.AccountWriteRepository
import com.moneymanager.domain.repository.write.AttributeTypeWriteRepository
import com.moneymanager.domain.repository.write.CategoryWriteRepository
import com.moneymanager.domain.repository.write.PersonAccountOwnershipWriteRepository
import com.moneymanager.domain.repository.write.PersonWriteRepository
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.components.AttributeGroupMover
import com.moneymanager.ui.components.LocalAttributeGroupMover
import com.moneymanager.ui.foundation.LocalStartupProbe
import com.moneymanager.ui.foundation.StartupMilestone
import com.moneymanager.ui.foundation.StartupProbe
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration

class AccountsScreenTest {
    @Test
    fun accountsScreen_displaysEmptyState_whenNoAccounts() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createAccountRepository(emptyList())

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

            // Then
            onNodeWithText("Your Accounts").assertIsDisplayed()
            onNodeWithText("No accounts yet. Add your first account!").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_displaysAccounts_whenAccountsExist() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val accounts =
                listOf(
                    Account(
                        id = AccountId(1L),
                        name = "Checking Account",
                        openingDate = now,
                    ),
                    Account(
                        id = AccountId(2L),
                        name = "Savings Account",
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

            // Then
            onNodeWithText("Checking Account").assertIsDisplayed()
            onNodeWithText("Savings Account").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_displaysAddAccountButton() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createAccountRepository(emptyList())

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

            // Then
            onNodeWithText("+ Add Account").assertIsDisplayed()
        }
    }

    @Test
    fun accountsScreen_opensCreateDialog_whenAddAccountClicked() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createAccountRepository(emptyList())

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

            onNodeWithText("+ Add Account").performClick()

            // Then
            onNodeWithText("Create New Account").assertIsDisplayed()
            onNodeWithText("Account Name").assertIsDisplayed()
        }
    }

    @Test
    fun createAccountDialog_searchesOwners() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createAccountRepository(emptyList())
            val people =
                listOf(
                    Person(id = PersonId(1L), firstName = "Alice", middleName = null, lastName = null),
                    Person(id = PersonId(2L), firstName = "Bob", middleName = null, lastName = null),
                )

            // When
            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = repository,
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(),
                        personRepository = createPersonRepository(people),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            onNodeWithText("+ Add Account").performClick()
            onNodeWithText("Add owner").performClick()
            onNode(hasSetTextAction() and hasText("Add owner")).performTextInput("ali")

            // Then - typing narrows the list to the matching person, and picking her fills an owner row
            onNodeWithText("Bob").assertDoesNotExist()
            onNodeWithText("Alice").performClick()
            onNode(hasSetTextAction() and hasText("Owner 1")).assert(hasText("Alice"))
            onNodeWithText("Remove").assertIsDisplayed()
        }
    }

    @Test
    fun editAccountDialog_addsOwnersOnePickerEach() {
        runMoneyManagerComposeUiTest {
            // Given
            val account = Account(id = AccountId(1L), name = "My Checking", openingDate = Clock.System.now())
            val people =
                listOf(
                    Person(id = PersonId(1L), firstName = "Alice", middleName = null, lastName = null),
                    Person(id = PersonId(2L), firstName = "Bob", middleName = null, lastName = null),
                )

            setContent {
                ProvideSchemaAwareScope {
                    AccountsScreen(
                        accountRepository = createAccountRepository(listOf(account)),
                        accountAttributeRepository = createAccountAttributeRepository(),
                        attributeTypeRepository = createAttributeTypeRepository(),
                        categoryRepository = createCategoryRepository(),
                        transactionRepository = createTransactionRepository(),
                        personRepository = createPersonRepository(people),
                        personAccountOwnershipRepository = createPersonAccountOwnershipRepository(),
                        maintenance = createMaintenance(),
                        scrollToAccountId = null,
                        onAccountClick = {},
                    )
                }
            }

            // When
            onNodeWithText("✏️").performClick()
            onNodeWithText("Edit Account").assertIsDisplayed()
            onNodeWithText("Add owner").performClick()
            onNodeWithText("Alice").performClick()
            onNodeWithText("Add owner").performClick()
            onNodeWithText("Bob").performClick()

            // Then - each owner has its own picker
            onNode(hasSetTextAction() and hasText("Owner 1")).assert(hasText("Alice"))
            onNode(hasSetTextAction() and hasText("Owner 2")).assert(hasText("Bob"))
            onAllNodesWithText("Remove").assertCountEquals(2)

            // And the empty picker creates a new person
            onNodeWithText("Add owner").performClick()
            onNodeWithText("+ Create New Person").performClick()
            onNodeWithText("Create New Person").assertIsDisplayed()
        }
    }

    @Test
    fun editAccountDialog_movesAnAttributeGroupToAnotherAccount() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val checking = Account(id = AccountId(1L), name = "My Checking", openingDate = now)
            val savings = Account(id = AccountId(2L), name = "Savings", openingDate = now)
            val moves = mutableListOf<Triple<AccountId, String, AccountId>>()
            val group =
                listOf(
                    AccountAttribute(10L, checking.id, AttributeType(AttributeTypeId(-5L), "account-sort-code"), "090128", "g1"),
                    AccountAttribute(11L, checking.id, AttributeType(AttributeTypeId(-4L), "account-account-number"), "12345678", "g1"),
                )
            val attributes: AccountAttributeWriteRepository =
                mock(MockMode.autoUnit) {
                    every { getByAccount(checking.id) } returns flowOf(group)
                    every { getByAccount(savings.id) } returns flowOf(emptyList())
                    every { getByType(any()) } returns flowOf(emptyList())
                }

            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(
                        LocalAttributeGroupMover provides AttributeGroupMover { from, key, to -> moves += Triple(from, key, to) },
                    ) {
                        AccountsScreen(
                            accountRepository = createAccountRepository(listOf(checking, savings)),
                            accountAttributeRepository = attributes,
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
            }

            // When
            onAllNodesWithText("✏️")[0].performClick()
            onNodeWithText("Move to account…").performClick()
            onNodeWithText("Move to another account").assertIsDisplayed()
            onNodeWithText("Move to").performClick()
            // The account's own card also says "Savings": the picker's option is the one in the menu, listed last.
            onAllNodesWithText("Savings").onLast().performClick()
            onNodeWithText("Move and re-import").performClick()

            // Then
            assertEquals(listOf(Triple(checking.id, "g1", savings.id)), moves)
        }
    }

    @Test
    fun accountCard_displaysAccountInformation() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val account =
                Account(
                    id = AccountId(1L),
                    name = "My Checking",
                    openingDate = now,
                )
            val repository = createAccountRepository(listOf(account))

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

            // Then
            onNodeWithText("My Checking").assertIsDisplayed()
        }
    }

    @Test
    fun accountCard_opensDeleteDialog_whenDeleteButtonClicked() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val account =
                Account(
                    id = AccountId(1L),
                    name = "Test Account",
                    openingDate = now,
                )
            val repository = createAccountRepository(listOf(account))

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

            // Click the delete button (trash icon)
            onNodeWithText("🗑️").performClick()

            // Then
            onNodeWithText("Delete Account?").assertIsDisplayed()
            onNodeWithText("Are you sure you want to delete \"Test Account\"?").assertIsDisplayed()
        }
    }

    @Test
    fun createAccountDialog_validatesRequiredFields() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createAccountRepository(emptyList())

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

            // Open dialog
            onNodeWithText("+ Add Account").performClick()

            // Try to create without filling fields
            onNodeWithText("Create").performClick()

            // Then
            onNodeWithText("Account name is required").assertIsDisplayed()
        }
    }

    @Test
    fun createAccountDialog_canBeDismissed() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createAccountRepository(emptyList())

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

            // Open dialog
            onNodeWithText("+ Add Account").performClick()
            onNodeWithText("Create New Account").assertIsDisplayed()

            // Click cancel
            onNodeWithText("Cancel").performClick()

            // Then - dialog should be dismissed
            onNodeWithText("Create New Account").assertDoesNotExist()
        }
    }

    @Test
    fun deleteAccountDialog_canBeDismissed() {
        runMoneyManagerComposeUiTest {
            // Given
            val now = Clock.System.now()
            val account =
                Account(
                    id = AccountId(1L),
                    name = "Test Account",
                    openingDate = now,
                )
            val repository = createAccountRepository(listOf(account))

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

            // Open delete dialog
            onNodeWithText("🗑️").performClick()
            onNodeWithText("Delete Account?").assertIsDisplayed()

            // Click cancel
            onNodeWithText("Cancel").performClick()

            // Then - dialog should be dismissed
            onNodeWithText("Delete Account?").assertDoesNotExist()
        }
    }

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

    private fun createAccountRepository(accounts: List<Account>): AccountWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllAccounts() } returns flowOf(accounts)
            every { getAccountById(any()) } returns flowOf(null)
            everySuspend { createAccount(any(), any()) } returns AccountId(999L)
            everySuspend { createAccountsBatch(any(), any()) } returns emptyList()
            everySuspend { updateAccount(any(), any()) } returns 1L
            everySuspend { updateAccountWithAttributes(any(), any(), any(), any(), any(), any()) } returns 1L
            everySuspend { countTransfersByAccount(any()) } returns 0L
            everySuspend { accountsWithTransfers(any()) } returns emptySet()
            everySuspend { getTransfersBetweenAccounts(any(), any()) } returns emptyList()
            everySuspend { getAccountIdsByAttribute(any(), any()) } returns emptySet()
        }

    private fun createTransactionRepository(
        balances: List<AccountBalance> = emptyList(),
        withTransactions: Set<AccountId> = emptySet(),
    ): TransactionWriteRepository =
        mock(MockMode.autoUnit) {
            every { getTransactionById(any()) } returns flowOf(null)
            every { getTransactionsByAccount(any()) } returns flowOf(emptyList())
            every { getTransactionsByDateRange(any(), any()) } returns flowOf(emptyList())
            every { getTransactionsByAccountAndDateRange(any(), any(), any()) } returns flowOf(emptyList())
            every { getAccountBalances() } returns flowOf(balances)
            every { getAccountIdsWithTransactions() } returns flowOf(withTransactions)
            everySuspend { getRunningBalanceByAccountPaginated(any(), any(), any(), any()) } returns
                PagingResult(emptyList(), PagingInfo(null, null, false))
            everySuspend { getRunningBalanceByAccountPaginatedBackward(any(), any(), any(), any(), any()) } returns
                PagingResult(emptyList(), PagingInfo(null, null, false))
            everySuspend { getPageContainingTransaction(any(), any(), any(), any()) } returns
                PageWithTargetIndex(emptyList(), PagingInfo(null, null, false), false)
        }

    private fun createCategoryRepository(): CategoryWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllCategories() } returns flowOf(emptyList())
            every { getCategoryBalances() } returns flowOf(emptyList())
            every { getCategoryById(any()) } returns flowOf(null)
            every { getTopLevelCategories() } returns flowOf(emptyList())
            every { getCategoriesByParent(any()) } returns flowOf(emptyList())
            everySuspend { createCategory(any(), any()) } returns 0L
        }

    private fun createPersonRepository(people: List<Person> = emptyList()): PersonWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllPeople() } returns flowOf(people)
            every { getPersonById(any()) } returns flowOf(null)
            everySuspend { createPerson(any(), any()) } returns PersonId(0L)
        }

    private fun createPersonAccountOwnershipRepository(): PersonAccountOwnershipWriteRepository =
        mock(MockMode.autoUnit) {
            every { getOwnershipsByPerson(any()) } returns flowOf(emptyList())
            every { getOwnershipsByAccount(any()) } returns flowOf(emptyList())
            every { getAllOwnerships() } returns flowOf(emptyList())
            every { getOwnershipById(any()) } returns flowOf(null)
            everySuspend { createOwnership(any(), any(), any()) } returns 0L
        }

    private fun createMaintenance(): Maintenance =
        mock(MockMode.autoUnit) {
            everySuspend { reindex() } returns Duration.ZERO
            everySuspend { vacuum() } returns Duration.ZERO
            everySuspend { analyze() } returns Duration.ZERO
            everySuspend { refreshMaterializedViews() } returns Duration.ZERO
            everySuspend { fullRefreshMaterializedViews() } returns Duration.ZERO
        }

    private fun createAccountAttributeRepository(): AccountAttributeWriteRepository =
        mock(MockMode.autoUnit) {
            every { getByAccount(any()) } returns flowOf(emptyList())
            every { getByType(any()) } returns flowOf(emptyList())
            everySuspend { insert(any(), any(), any()) } returns 0L
            everySuspend { insertInCreationMode(any(), any(), any()) } returns 0L
        }

    private fun createAttributeTypeRepository(): AttributeTypeWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAll() } returns flowOf(emptyList())
            every { getById(any()) } returns flowOf(null)
            every { getByName(any()) } returns flowOf(null)
            everySuspend { getOrCreate(any()) } returns AttributeTypeId(0L)
        }
}
