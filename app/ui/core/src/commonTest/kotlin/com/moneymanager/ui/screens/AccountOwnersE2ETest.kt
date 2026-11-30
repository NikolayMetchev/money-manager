package com.moneymanager.ui.screens

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.database.DatabaseManager
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.ui.test.MoneyManagerTestApp
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.AfterTest
import kotlin.test.Test

/** Owners picked in the account dialogs are saved: several of them, existing people and new ones. */
@OptIn(ExperimentalTestApi::class)
class AccountOwnersE2ETest {
    private var testDbLocation: DbLocation? = null

    @AfterTest
    fun cleanup() {
        testDbLocation?.let { deleteTestDatabase(it) }
    }

    @Test
    fun editAccount_addsASecondExistingOwner() {
        runMoneyManagerComposeUiTest {
            testDbLocation = createTestDatabaseLocation()
            val databaseManager = createTestDatabaseManager()
            setContent {
                MoneyManagerTestApp(
                    databaseManager = OwnersTestDatabaseManager(databaseManager, testDbLocation!!),
                    appVersion = AppVersion("1.0.0-test"),
                )
            }
            waitUntilAtLeastOneExists(hasText("Your Accounts"), timeoutMillis = 20000)

            // Create an account owned by Alice, with Bob created but left out
            onNodeWithText("+ Add Account", useUnmergedTree = true).performClick()
            waitUntilExactlyOneExists(hasText("Create New Account"), timeoutMillis = 5000)
            onNodeWithText("Account Name").performTextInput("Joint Account")
            createPersonFromOwners("Alice")
            createPersonFromOwners("Bob")
            onAllNodesWithText("Remove")[1].performClick()
            waitForIdle()
            onAllNodesWithText("Create").onLast().performClick()
            waitUntilDoesNotExist(hasText("Create New Account"), timeoutMillis = 10000)
            waitUntilExactlyOneExists(hasText("Owners: Alice"), timeoutMillis = 5000)

            // Edit it and tick Bob, who already exists
            onNodeWithText("✏️").performClick()
            waitUntilExactlyOneExists(hasText("Edit Account"), timeoutMillis = 5000)
            onNodeWithText("Add owner").performClick()
            onAllNodesWithText("Bob").onLast().performClick()
            waitForIdle()
            onNodeWithText("Save").performClick()
            waitUntilDoesNotExist(hasText("Edit Account"), timeoutMillis = 10000)

            waitUntilExactlyOneExists(hasText("Owners: Alice, Bob"), timeoutMillis = 5000)
        }
    }

    private fun ComposeUiTest.createPersonFromOwners(firstName: String) {
        onNodeWithText("Add owner").performClick()
        onNodeWithText("+ Create New Person").performClick()
        waitUntilExactlyOneExists(hasText("First Name *"), timeoutMillis = 5000)
        onNodeWithText("First Name *").performTextInput(firstName)
        onAllNodesWithText("Create").onLast().performClick()
        waitUntilDoesNotExist(hasText("First Name *"), timeoutMillis = 10000)
        waitForIdle()
    }
}

private class OwnersTestDatabaseManager(
    private val databaseManager: DatabaseManager,
    private val testLocation: DbLocation,
) : DatabaseManager by databaseManager {
    override fun getDefaultLocation(): DbLocation = testLocation
}
