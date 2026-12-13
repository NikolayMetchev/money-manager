@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.importengineapi.createAccount
import com.moneymanager.importengineapi.createTrade
import com.moneymanager.localsettings.MemoryLocalSettings
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.test.database.DbTest
import com.moneymanager.ui.MoneyManagerApp
import com.moneymanager.ui.foundation.LocalUiStateStore
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Instant

private const val TIMEOUT_MS = 20_000L

/** Ordinary journeys through the screens: open one, change something through its dialog, move on. */
class ScreenJourneysE2ETest : DbTest() {
    @BeforeTest
    fun openDatabase() = runTest { openTestDatabase() }

    private val opening = Instant.fromEpochMilliseconds(0)

    private suspend fun prepare() {
        repositories.settingsRepository.setSetupWizardCompleted(true)
        repositories.settingsRepository.setDefaultCurrencyId(
            repositories.currencyRepository
                .getAllCurrencies()
                .first()
                .first()
                .id,
        )
    }

    private suspend fun account(name: String): AccountId =
        repositories.importEngine.createAccount(Account(id = AccountId(0), name = name, openingDate = opening), Source.Manual)

    private fun ComposeUiTest.showApp(start: Screen) {
        val services = repositories.toAppServices(repositories.importEngine)
        val uiState = UiStateStore(MemoryLocalSettings()).apply { put("lastScreen", Screen.serializer(), start) }
        setContent {
            CompositionLocalProvider(LocalUiStateStore provides uiState) {
                MoneyManagerApp(
                    appVersion = AppVersion("test"),
                    databaseLocation = DbLocation("test"),
                    services = services,
                    onRequestSwitchDatabase = {},
                )
            }
        }
    }

    private fun ComposeUiTest.await(text: String) {
        waitUntilAtLeastOneExists(hasText(text, substring = true), timeoutMillis = TIMEOUT_MS)
    }

    private fun ComposeUiTest.awaitGone(text: String) {
        waitUntilDoesNotExist(hasText(text), timeoutMillis = TIMEOUT_MS)
    }

    private fun ComposeUiTest.click(
        text: String,
        index: Int = 0,
    ) {
        waitUntilAtLeastOneExists(hasText(text), timeoutMillis = TIMEOUT_MS)
        onAllNodesWithText(text)[index].performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.type(
        label: String,
        value: String,
    ) {
        val field = onNode(hasText(label) and hasSetTextAction())
        // Only a dialog with more fields than fit scrolls.
        val _ = runCatching { field.performScrollTo() }
        field.performTextReplacement(value)
        waitForIdle()
    }

    @Test
    fun aTransactionAndATradeAreEditedAndOneIsDeleted() {
        runMoneyManagerComposeUiTest {
            var mainId = AccountId(0)
            runBlocking {
                prepare()
                mainId = account("Main")
                val other = account("Other")
                val currencies = repositories.currencyRepository.getAllCurrencies().first()
                val first = currencies[0]
                val second = currencies[1]
                createRecordedTransfer(
                    Transfer(
                        id = TransferId(0),
                        timestamp = Instant.parse("2024-03-01T12:00:00Z"),
                        description = "Rent",
                        sourceAccountId = mainId,
                        targetAccountId = other,
                        amount = Money.fromDisplayValue(BigDecimal("100"), first),
                    ),
                )
                repositories.importEngine.createTrade(
                    timestamp = Instant.parse("2024-03-02T12:00:00Z"),
                    description = "Exchange",
                    fromAccountId = mainId,
                    fromAmount = Money.fromDisplayValue(BigDecimal("10"), first),
                    toAccountId = mainId,
                    toAmount = Money.fromDisplayValue(BigDecimal("12"), second),
                )
                repositories.maintenanceService.refreshMaterializedViews()
            }
            showApp(Screen.Accounts())
            click("Main")
            await("Rent")

            // Holding the column header's info icon explains the row icons.
            onNodeWithContentDescription("Transaction type").performTouchInput { longClick() }
            await("Transaction type")
            waitForIdle()

            // The other side of the transfer opens that account, and Back returns.
            click("Other")
            click("← Back")
            await("Show excluded")

            // The newest row is the trade: its pencil opens the trade dialog.
            click("✏️", index = 0)
            await("Excluded from balances")
            click("Cancel")
            awaitGone("Excluded from balances")

            // The transfer's pencil comes after the trade's two legs.
            onAllNodesWithText("✏️")[onAllNodesWithText("✏️").fetchSemanticsNodes().size - 1].performClick()
            await("Edit Transaction")
            type("Description", "Rent for March")
            click("+ Add Attribute")
            type("Type", "Reference")
            type("Value", "R-1")
            onAllNodes(isToggleable()).onLast().performClick()
            click("Update")
            awaitGone("Edit Transaction")
            await("Show excluded")

            val deleteButtons = onAllNodesWithTag("deleteTransactionButton")
            deleteButtons[0].performClick()
            await("Delete Transaction")
            click("Delete")
            awaitGone("Delete Transaction")
        }
    }

    @Test
    fun aPersonAndAnAccountAreEditedFromTheirLists() {
        runMoneyManagerComposeUiTest {
            runBlocking {
                prepare()
                account("Joint")
            }
            showApp(Screen.People)

            click("+ Add Person")
            onNode(hasText("First Name *") and hasSetTextAction()).performTextInput("Sam")
            click("+ Add Attribute")
            type("Type", "Nickname")
            type("Value", "S")
            click("Create")
            await("Sam")

            onNodeWithContentDescription("Edit Sam").performClick()

            await("First Name *")
            type("Last Name", "Smith")
            type("Value", "Sammy")
            click("Save")
            await("Sam Smith")

            click("Accounts")
            await("Joint")
            click("✏️")
            await("Edit Account")
            type("Account Name", "Joint savings")
            click("+ Add Attribute")
            type("Type", "Branch")
            type("Value", "High Street")
            click("Save")
            await("Joint savings")

            click("✏️")
            await("Edit Account")
            type("Value", "Low Street")
            click("Save")
            awaitGone("Edit Account")
        }
    }

    @Test
    fun everyImportsTabAndTheScreensItOpensCanBeReached() {
        runMoneyManagerComposeUiTest {
            runBlocking { prepare() }
            showApp(Screen.Imports())
            await("Files")
            // Here, not by coming back at the end: returning to Files races the device harness's two layout threads.
            click("Ignored (0)")

            click("Strategies")
            await("Import Strategies")
            click("Imports")
            click("API")
            await("API Sessions")
            click("Strategies")
            await("API Import Strategies")
            click("Imports")
            click("API")
            click("+ Connect")
            click("Imports")
            click("Misc")
            click("Timeline")
            click("Reconciliation")
            click("Manual Entries")
            await("No pending manual entries.")
            click("Card Last-4")
            click("Statement Balances")
            click("External Account Reconciliation")
            click("Payslips")
            click("P60")
        }
    }
}
