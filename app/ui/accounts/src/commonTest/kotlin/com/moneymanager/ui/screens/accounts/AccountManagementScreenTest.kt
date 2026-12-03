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
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountAttribute
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.repository.write.AccountAttributeWriteRepository
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.components.AttributeGroupMover
import com.moneymanager.ui.components.LocalAttributeGroupMover
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock

internal class AccountManagementScreenTest : AccountsScreenFixture() {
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
}
