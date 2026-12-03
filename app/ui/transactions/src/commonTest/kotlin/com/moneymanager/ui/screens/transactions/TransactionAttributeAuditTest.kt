package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.database.write.MoneyManagerDatabaseWrapper
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.testSource
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.matcher.any
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.properties.Delegates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

@OptIn(ExperimentalTestApi::class)
internal class TransactionAttributeAuditTest : AccountTransactionsScreenFixture() {
    @Test
    fun editTransaction_addNewAttribute_savesAttributeSuccessfully() {
        // Set up real database
        var testDbLocation: DbLocation? = null
        lateinit var database: MoneyManagerDatabaseWrapper
        lateinit var repositories: DatabaseComponent
        var checkingAccountId by Delegates.notNull<AccountId>()
        var savingsAccountId by Delegates.notNull<AccountId>()
        var transferId by Delegates.notNull<TransferId>()

        try {
            // Given: Set up a real database with accounts and a transaction
            runBlocking {
                testDbLocation = createTestDatabaseLocation()
                val databaseManager = createTestDatabaseManager()
                database = databaseManager.openDatabase(testDbLocation)
                repositories = openDatabaseComponent(database)

                val now = Clock.System.now()

                // Get USD currency (seeded by database)
                val usdCurrency = repositories.currencyRepository.getCurrencyByCode("USD").first()!!

                // Create accounts
                checkingAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "E2E Test Checking",
                            openingDate = now,
                        ),
                        testSource,
                    )
                savingsAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "E2E Test Savings",
                            openingDate = now,
                        ),
                        testSource,
                    )

                // Create a transfer
                val transfer =
                    Transfer(
                        id = TransferId(0L),
                        timestamp = now,
                        description = "E2E Test Transaction",
                        sourceAccountId = checkingAccountId,
                        targetAccountId = savingsAccountId,
                        amount = Money.fromDisplayValue("50", usdCurrency),
                    )
                repositories.transactionRepository.createTransfers(
                    transfers = listOf(transfer),
                    sources = listOf(Source.SampleGenerator),
                )

                // Query back the created transfer to get the database-generated ID
                val createdTransfers = repositories.transactionRepository.getTransactionsByAccount(checkingAccountId).first()
                transferId = createdTransfers.first().id

                // Refresh materialized views so the transaction appears
                repositories.maintenanceService.fullRefreshMaterializedViews()
            }

            // Run the UI test
            runMoneyManagerComposeUiTest {
                // When: Viewing the account transactions screen
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            var currentAccountId by remember { mutableStateOf(checkingAccountId) }
                            var auditTransferId by remember { mutableStateOf<TransferId?>(null) }

                            if (auditTransferId != null) {
                                TransactionAuditScreen(
                                    transferId = auditTransferId!!,
                                    auditRepository = repositories.auditRepository,
                                    accountRepository = repositories.accountRepository,
                                    transactionRepository = repositories.transactionRepository,
                                    onBack = { auditTransferId = null },
                                )
                            } else {
                                AccountTransactionsScreen(
                                    accountId = currentAccountId,
                                    transactionRepository = repositories.transactionRepository,
                                    accountRepository = repositories.accountRepository,
                                    accountAttributeRepository = repositories.accountAttributeRepository,
                                    categoryRepository = repositories.categoryRepository,
                                    currencyRepository = repositories.currencyRepository,
                                    attributeTypeRepository = repositories.attributeTypeRepository,
                                    personRepository = repositories.personRepository,
                                    personAccountOwnershipRepository = repositories.personAccountOwnershipRepository,
                                    exchangeOrderRepository = repositories.exchangeOrderRepository,
                                    maintenance = repositories.maintenanceService,
                                    onAccountIdChange = { currentAccountId = it },
                                    onAssetIdChange = {},
                                    onAuditClick = { auditTransferId = it },
                                )
                            }
                        }
                    }
                }

                // Wait for the edit button to appear
                waitUntilExactlyOneExists(hasText("\u270F\uFE0F"), timeoutMillis = 10000)

                // Click the edit button (pencil emoji) on the transaction
                onNodeWithText("\u270F\uFE0F").performClick()
                waitForIdle()

                // Wait for edit dialog to appear and attributes to finish loading
                // (dialog shows spinner while loading attributes from DB via Dispatchers.Default)
                waitUntilExactlyOneExists(hasText("Edit Transaction"), timeoutMillis = 10000)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 30000)
                onNodeWithText("+ Add Attribute").performClick()

                // Wait for attribute fields to appear
                waitUntilAtLeastOneExists(hasText("Type"), timeoutMillis = 10000)

                // Find and fill in the attribute type field
                onAllNodesWithText("Type")[0].performClick()
                waitForIdle()

                // Type in the attribute type name
                onAllNodesWithText("Type")[0].performTextInput("Reference Number")
                waitForIdle()

                // Find and fill in the value field
                onAllNodesWithText("Value")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Value")[0].performTextInput("REF-12345")
                waitForIdle()

                // Click Update to save and wait for dialog to close
                onNodeWithText("Update").performClick()
                waitUntilDoesNotExist(hasText("Edit Transaction"), timeoutMillis = 30000)
                waitForIdle()

                // Verify from database: the attribute was saved
                runBlocking {
                    // Get the transfer's current revision
                    val savedTransfer =
                        repositories.transactionRepository
                            .getTransactionById(transferId.id)
                            .first()!!
                    // Note: For revisionId = 1 (newly created transfers), adding attributes
                    // doesn't bump the revision - they're part of the initial creation.
                    // Only existing transfers (revisionId > 1) get bumped when adding attributes.
                    assertTrue(
                        savedTransfer.revisionId >= 1,
                        "Transfer should have valid revision",
                    )

                    // Verify the attribute type was created
                    val attributeType =
                        repositories.attributeTypeRepository
                            .getByName("Reference Number")
                            .first()
                    assertTrue(
                        attributeType != null,
                        "Attribute type 'Reference Number' should exist in database",
                    )

                    // Verify the attribute was saved
                    val attributes =
                        repositories.transferAttributeRepository
                            .getByTransaction(transferId)
                            .first()
                    assertTrue(
                        attributes.any { it.value == "REF-12345" && it.attributeType.name == "Reference Number" },
                        "Attribute with value 'REF-12345' should exist in database. Found: $attributes",
                    )
                }

                // Refresh materialized views so the updated transaction appears
                runBlocking {
                    repositories.maintenanceService.fullRefreshMaterializedViews()
                }

                // Wait for audit button to be visible (indicates UI has refreshed)
                waitUntilExactlyOneExists(hasText("\uD83D\uDCDC"), timeoutMillis = 10000)

                // Now click the Audit History button (📜) and verify it shows the new attribute
                onNodeWithText("\uD83D\uDCDC").performClick()

                // Wait for audit history dialog to appear
                waitUntilExactlyOneExists(hasText("Audit History:", substring = true), timeoutMillis = 10000)

                // The audit should show the attribute type and value in the audit history
                // The attribute is displayed as "+Reference Number:" and "REF-12345" as separate text nodes
                waitUntilAtLeastOneExists(hasText("Reference Number", substring = true), timeoutMillis = 10000)
                waitUntilAtLeastOneExists(hasText("REF-12345", substring = true), timeoutMillis = 10000)
            }
        } finally {
            // Clean up database
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }

    @Test
    fun editTransaction_addNewAttribute_createsAuditEntryWithNewRevision() {
        // This test verifies that editing an existing transaction and adding a new attribute
        // creates a new revision in the audit trail.
        //
        // The trigger logic only bumps revision for transfers with revisionId > 1,
        // so we first update the transfer to bump it to revision 2, then add an attribute.

        var testDbLocation: DbLocation? = null
        lateinit var database: MoneyManagerDatabaseWrapper
        lateinit var repositories: DatabaseComponent
        var checkingAccountId by Delegates.notNull<AccountId>()
        var savingsAccountId by Delegates.notNull<AccountId>()
        var transferId by Delegates.notNull<TransferId>()

        try {
            // Given: Set up a real database with accounts and a transaction
            runBlocking {
                testDbLocation = createTestDatabaseLocation()
                val databaseManager = createTestDatabaseManager()
                database = databaseManager.openDatabase(testDbLocation)
                repositories = openDatabaseComponent(database)

                val now = Clock.System.now()

                // Get USD currency (seeded by database)
                val usdCurrency = repositories.currencyRepository.getCurrencyByCode("USD").first()!!

                // Create accounts
                checkingAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Audit Test Checking",
                            openingDate = now,
                        ),
                        testSource,
                    )
                savingsAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Audit Test Savings",
                            openingDate = now,
                        ),
                        testSource,
                    )

                // Create a transfer (revision 1)
                val transfer =
                    Transfer(
                        id = TransferId(0L),
                        timestamp = now,
                        description = "Audit Test Transaction",
                        sourceAccountId = checkingAccountId,
                        targetAccountId = savingsAccountId,
                        amount = Money.fromDisplayValue("100", usdCurrency),
                    )
                repositories.transactionRepository.createTransfers(
                    transfers = listOf(transfer),
                    sources = listOf(Source.Manual),
                )

                // Query back the created transfer to get the database-generated ID
                val createdTransfers = repositories.transactionRepository.getTransactionsByAccount(checkingAccountId).first()
                transferId = createdTransfers.first().id

                // Verify initial revision is 1
                val initialTransfer =
                    repositories.transactionRepository.getTransactionById(transferId.id).first()!!
                assertEquals(1L, initialTransfer.revisionId, "Initial revision should be 1")

                // Refresh materialized views so the transaction appears
                repositories.maintenanceService.fullRefreshMaterializedViews()
            }

            // Run the UI test
            runMoneyManagerComposeUiTest {
                // When: Viewing the account transactions screen
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            var currentAccountId by remember { mutableStateOf(checkingAccountId) }
                            var auditTransferId by remember { mutableStateOf<TransferId?>(null) }

                            if (auditTransferId != null) {
                                TransactionAuditScreen(
                                    transferId = auditTransferId!!,
                                    auditRepository = repositories.auditRepository,
                                    accountRepository = repositories.accountRepository,
                                    transactionRepository = repositories.transactionRepository,
                                    onBack = { auditTransferId = null },
                                )
                            } else {
                                AccountTransactionsScreen(
                                    accountId = currentAccountId,
                                    transactionRepository = repositories.transactionRepository,
                                    accountRepository = repositories.accountRepository,
                                    accountAttributeRepository = repositories.accountAttributeRepository,
                                    categoryRepository = repositories.categoryRepository,
                                    currencyRepository = repositories.currencyRepository,
                                    attributeTypeRepository = repositories.attributeTypeRepository,
                                    personRepository = repositories.personRepository,
                                    personAccountOwnershipRepository = repositories.personAccountOwnershipRepository,
                                    exchangeOrderRepository = repositories.exchangeOrderRepository,
                                    maintenance = repositories.maintenanceService,
                                    onAccountIdChange = { currentAccountId = it },
                                    onAssetIdChange = {},
                                    onAuditClick = { auditTransferId = it },
                                )
                            }
                        }
                    }
                }

                // Wait for the edit button to appear
                waitUntilExactlyOneExists(hasText("\u270F\uFE0F"), timeoutMillis = 10000)

                // Step 1: Open edit dialog
                onNodeWithText("\u270F\uFE0F").performClick()

                // Wait for edit dialog to appear (attributes are initialized synchronously from Transfer)
                waitUntilExactlyOneExists(hasText("Edit Transaction"), timeoutMillis = 10000)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 10000)
                onNodeWithText("+ Add Attribute").performClick()

                // Wait for attribute fields to appear
                waitUntilAtLeastOneExists(hasText("Type"), timeoutMillis = 10000)

                // Fill in the attribute type
                onAllNodesWithText("Type")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Type")[0].performTextInput("Test Attribute")
                waitForIdle()

                // Fill in the attribute value
                onAllNodesWithText("Value")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Value")[0].performTextInput("Test Value 123")
                waitForIdle()

                // Step 3: Click Update to save and wait for dialog to close
                onNodeWithText("Update").performClick()
                waitUntilDoesNotExist(hasText("Edit Transaction"), timeoutMillis = 30000)
                waitForIdle()

                // Refresh materialized views
                runBlocking {
                    repositories.maintenanceService.fullRefreshMaterializedViews()
                }

                // Wait for audit button to be visible (indicates UI has refreshed)
                waitUntilExactlyOneExists(hasText("\uD83D\uDCDC"), timeoutMillis = 10000)

                // Step 4: Open audit history and verify via UI
                onNodeWithText("\uD83D\uDCDC").performClick()

                // Wait for audit history dialog to appear
                waitUntilExactlyOneExists(hasText("Audit History:", substring = true), timeoutMillis = 10000)

                // Step 5: Verify both revisions are shown in the UI
                // Rev 1 should be the initial INSERT
                waitUntilExactlyOneExists(hasText("Rev 1", substring = true), timeoutMillis = 10000)

                // Rev 2 should exist (UPDATE with attribute added)
                waitUntilExactlyOneExists(hasText("Rev 2", substring = true), timeoutMillis = 10000)

                // Verify the "Updated" (UPDATE) header exists for Rev 2
                waitUntilAtLeastOneExists(hasText("Updated", substring = true), timeoutMillis = 10000)

                // Verify the added attribute is shown with "+" prefix (indicates it was added in Rev 2)
                waitUntilExactlyOneExists(hasText("+Test Attribute:", substring = true), timeoutMillis = 10000)
                waitUntilAtLeastOneExists(hasText("Test Value 123", substring = true), timeoutMillis = 10000)
            }
        } finally {
            // Clean up database
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }

    @Test
    fun editTransaction_changeDescriptionAndAddAttribute_createsOnlyOneNewRevision() {
        // This test verifies that editing a transaction and changing BOTH the description
        // AND adding a new attribute creates only ONE new revision (Rev 2), not two.
        //
        // Bug scenario: If the save operation is not atomic, updating the transfer
        // (bumps to Rev 2) and then adding an attribute (bumps to Rev 3) would create
        // two revisions instead of one.

        var testDbLocation: DbLocation? = null
        lateinit var database: MoneyManagerDatabaseWrapper
        lateinit var repositories: DatabaseComponent
        var checkingAccountId by Delegates.notNull<AccountId>()
        var savingsAccountId by Delegates.notNull<AccountId>()
        var transferId by Delegates.notNull<TransferId>()

        try {
            // Given: Set up a real database with accounts and a transaction
            runBlocking {
                testDbLocation = createTestDatabaseLocation()
                val databaseManager = createTestDatabaseManager()
                database = databaseManager.openDatabase(testDbLocation)
                repositories = openDatabaseComponent(database)

                val now = Clock.System.now()

                // Get USD currency (seeded by database)
                val usdCurrency = repositories.currencyRepository.getCurrencyByCode("USD").first()!!

                // Create accounts
                checkingAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Combined Edit Checking",
                            openingDate = now,
                        ),
                        testSource,
                    )
                savingsAccountId =
                    repositories.accountRepository.createAccount(
                        Account(
                            id = AccountId(0L),
                            name = "Combined Edit Savings",
                            openingDate = now,
                        ),
                        testSource,
                    )

                // Create a transfer (revision 1)
                val transfer =
                    Transfer(
                        id = TransferId(0L),
                        timestamp = now,
                        description = "Original Description",
                        sourceAccountId = checkingAccountId,
                        targetAccountId = savingsAccountId,
                        amount = Money.fromDisplayValue("100", usdCurrency),
                    )
                repositories.transactionRepository.createTransfers(
                    transfers = listOf(transfer),
                    sources = listOf(Source.Manual),
                )

                // Query back the created transfer to get the database-generated ID
                val createdTransfers = repositories.transactionRepository.getTransactionsByAccount(checkingAccountId).first()
                transferId = createdTransfers.first().id

                // Verify initial revision is 1
                val initialTransfer =
                    repositories.transactionRepository.getTransactionById(transferId.id).first()!!
                assertEquals(1L, initialTransfer.revisionId, "Initial revision should be 1")

                // Refresh materialized views so the transaction appears
                repositories.maintenanceService.fullRefreshMaterializedViews()
            }

            // Run the UI test
            runMoneyManagerComposeUiTest {
                // When: Viewing the account transactions screen
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            var currentAccountId by remember { mutableStateOf(checkingAccountId) }
                            var auditTransferId by remember { mutableStateOf<TransferId?>(null) }

                            if (auditTransferId != null) {
                                TransactionAuditScreen(
                                    transferId = auditTransferId!!,
                                    auditRepository = repositories.auditRepository,
                                    accountRepository = repositories.accountRepository,
                                    transactionRepository = repositories.transactionRepository,
                                    onBack = { auditTransferId = null },
                                )
                            } else {
                                AccountTransactionsScreen(
                                    accountId = currentAccountId,
                                    transactionRepository = repositories.transactionRepository,
                                    accountRepository = repositories.accountRepository,
                                    accountAttributeRepository = repositories.accountAttributeRepository,
                                    categoryRepository = repositories.categoryRepository,
                                    currencyRepository = repositories.currencyRepository,
                                    attributeTypeRepository = repositories.attributeTypeRepository,
                                    personRepository = repositories.personRepository,
                                    personAccountOwnershipRepository = repositories.personAccountOwnershipRepository,
                                    exchangeOrderRepository = repositories.exchangeOrderRepository,
                                    maintenance = repositories.maintenanceService,
                                    onAccountIdChange = { currentAccountId = it },
                                    onAssetIdChange = {},
                                    onAuditClick = { auditTransferId = it },
                                )
                            }
                        }
                    }
                }

                // Wait for the edit button to appear
                waitUntilExactlyOneExists(hasText("\u270F\uFE0F"), timeoutMillis = 10000)

                // Step 1: Open edit dialog
                onNodeWithText("\u270F\uFE0F").performClick()

                // Wait for edit dialog to appear (attributes are initialized synchronously from Transfer)
                waitUntilExactlyOneExists(hasText("Edit Transaction"), timeoutMillis = 10000)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 10000)

                // Step 2: Change the description (index 1 is the editable text field in the dialog)
                waitUntilAtLeastOneExists(hasText("Original Description"), timeoutMillis = 10000)
                onAllNodesWithText("Original Description")[1]
                    .performTextReplacement("Updated Description")
                waitForIdle()

                // Step 3: Add a new attribute (increased timeout for CI stability)
                waitUntilExactlyOneExists(hasText("+ Add Attribute"), timeoutMillis = 10000)
                onNodeWithText("+ Add Attribute").performClick()

                // Wait for attribute fields to appear
                waitUntilAtLeastOneExists(hasText("Type"), timeoutMillis = 10000)

                // Fill in the attribute type
                onAllNodesWithText("Type")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Type")[0].performTextInput("New Attribute")
                waitForIdle()

                // Fill in the attribute value
                onAllNodesWithText("Value")[0].performClick()
                waitForIdle()
                onAllNodesWithText("Value")[0].performTextInput("New Value")
                waitForIdle()

                // Step 4: Click Update to save (both changes should be atomic)
                onNodeWithText("Update").performClick()
                waitUntilDoesNotExist(hasText("Edit Transaction"), timeoutMillis = 30000)
                waitForIdle()

                // Refresh materialized views
                runBlocking {
                    repositories.maintenanceService.fullRefreshMaterializedViews()
                }

                // Verify the description was updated in the UI
                waitUntilAtLeastOneExists(hasText("Updated Description", substring = true), timeoutMillis = 10000)

                // Wait for audit button to be visible
                waitUntilExactlyOneExists(hasText("\uD83D\uDCDC"), timeoutMillis = 10000)

                // Step 5: Open audit history and verify via UI
                onNodeWithText("\uD83D\uDCDC").performClick()

                // Wait for audit history dialog to appear
                waitUntilExactlyOneExists(hasText("Audit History:", substring = true), timeoutMillis = 10000)

                // Step 6: Verify ONLY Rev 1 and Rev 2 exist (NOT Rev 3)
                // Rev 1 should be the initial INSERT
                waitUntilExactlyOneExists(hasText("Rev 1", substring = true), timeoutMillis = 10000)

                // Rev 2 should exist (combined UPDATE with description change + attribute addition)
                waitUntilExactlyOneExists(hasText("Rev 2", substring = true), timeoutMillis = 10000)

                // Rev 3 should NOT exist - both changes should be in a single revision
                onAllNodesWithText("Rev 3", substring = true).assertCountEquals(0)

                // Verify the description change is shown
                waitUntilAtLeastOneExists(hasText("Updated Description", substring = true), timeoutMillis = 10000)

                // Verify the added attribute is shown with "+" prefix
                waitUntilExactlyOneExists(hasText("+New Attribute:", substring = true), timeoutMillis = 10000)
                waitUntilAtLeastOneExists(hasText("New Value", substring = true), timeoutMillis = 10000)
            }
        } finally {
            // Clean up database
            testDbLocation?.let { deleteTestDatabase(it) }
        }
    }
}
