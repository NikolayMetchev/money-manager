package com.moneymanager.ui.screens
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.database.DatabaseManager
import com.moneymanager.database.di.DatabaseComponent
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.test.database.createAccount
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.hasDisplayValue
import com.moneymanager.test.database.installBuiltInCsvStrategies
import com.moneymanager.test.database.upsertCurrencyByCode
import com.moneymanager.ui.test.MoneyManagerTestApp
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * End-to-end test for the Manual Entries tab: a Wise assets fee (matched by the seeded
 * manual-entry rule) is listed as missing its interest transfer, and entering
 * an amount creates the mirrored interest transfer, linked to the fee by an "interest" relationship.
 */
@OptIn(ExperimentalTestApi::class)
class ManualEntriesE2ETest {
    private var testDbLocation: DbLocation? = null

    @AfterTest
    fun cleanup() {
        testDbLocation?.let { location ->
            deleteTestDatabase(location)
        }
    }

    @Test
    fun manualEntries_createsCompanionInterestTransferForAssetsFee() {
        runMoneyManagerComposeUiTest {
            testDbLocation = createTestDatabaseLocation()
            val databaseManager = createTestDatabaseManager()
            lateinit var databaseComponent: DatabaseComponent
            var wiseEurOrNull: AccountId? = null
            val feeTimestamp = Instant.fromEpochMilliseconds(1717340000000L)

            runBlocking {
                val db = databaseManager.openDatabase(testDbLocation!!)
                databaseComponent = openDatabaseComponent(db)
                databaseComponent.installBuiltInCsvStrategies()

                val wiseEur =
                    databaseComponent.accountRepository.createAccount(
                        Account(id = AccountId(0), name = "Wise: EUR", openingDate = feeTimestamp),
                    )
                val wiseFees =
                    databaseComponent.accountRepository.createAccount(
                        Account(id = AccountId(0), name = "Wise: EUR Fees", openingDate = feeTimestamp),
                    )
                wiseEurOrNull = wiseEur
                val currencyId = databaseComponent.currencyRepository.upsertCurrencyByCode("EUR", "Euro")
                val currency = databaseComponent.currencyRepository.getCurrencyById(currencyId).first()!!

                // An imported Wise assets fee that still lacks its interest companion
                val fee =
                    Transfer(
                        id = TransferId(0L),
                        timestamp = feeTimestamp,
                        description = "Assets fee 18326272",
                        sourceAccountId = wiseEur,
                        targetAccountId = wiseFees,
                        amount = Money.fromDisplayValue("0.06", currency),
                    )
                val entryType = databaseComponent.attributeTypeRepository.getOrCreate(WellKnownIds.MANUAL_ENTRY_ATTR_TYPE_NAME)
                databaseComponent.transactionRepository.createTransfers(
                    transfers = listOf(fee),
                    newAttributes = mapOf(fee.id to listOf(NewAttribute(entryType, "Interest earned"))),
                    sources = listOf(Source.SampleGenerator),
                )
            }

            val testDatabaseManager =
                ManualEntriesTestDatabaseManager(
                    databaseManager = databaseManager,
                    testLocation = testDbLocation!!,
                )

            setContent {
                MoneyManagerTestApp(
                    databaseManager = testDatabaseManager,
                    appVersion = AppVersion("1.0.0-test"),
                )
            }

            waitForIdle()
            waitUntilAtLeastOneExists(hasText("Your Accounts"), timeoutMillis = 20000)

            // Navigate to Imports > Reconciliation > Manual Entries. The sub-tab is clicked before the
            // screen's own "Manual Entries" header exists, so the label matches only the tab.
            waitUntilAtLeastOneExists(hasText("Imports"), timeoutMillis = 10000)
            onNodeWithText("Imports", useUnmergedTree = true).performClick()
            waitForIdle()
            waitUntilAtLeastOneExists(hasText("Reconciliation"), timeoutMillis = 15000)
            onNodeWithText("Reconciliation", useUnmergedTree = true).performClick()
            waitForIdle()
            waitUntilAtLeastOneExists(hasText("Manual Entries"), timeoutMillis = 15000)
            onNodeWithText("Manual Entries", useUnmergedTree = true).performClick()
            waitForIdle()

            // The assets fee is listed under the seeded Wise manual-entry rule
            waitUntilAtLeastOneExists(hasText("Wise CSV — Interest earned"), timeoutMillis = 15000)
            waitUntilAtLeastOneExists(hasText("Assets fee 18326272"), timeoutMillis = 10000)

            // Entering an amount enables the create button
            onNodeWithText("Amount (EUR)").performTextInput("1.23")
            waitUntilAtLeastOneExists(hasText("Create 1 transaction") and isEnabled(), timeoutMillis = 10000)
            onNodeWithText("Create 1 transaction").performClick()

            // The fee disappears once its companion exists
            waitUntilDoesNotExist(hasText("Assets fee 18326272"), timeoutMillis = 30000)
            waitForIdle()
            waitUntilAtLeastOneExists(hasText("No pending manual entries."), timeoutMillis = 15000)

            // The interest comes from the account the rule names, not from the fee account
            runBlocking {
                val wiseEur = assertNotNull(wiseEurOrNull)
                val companion =
                    databaseComponent.transactionRepository
                        .getTransactionsByAccount(wiseEur)
                        .first()
                        .singleOrNull { it.description == "Interest earned" }
                assertNotNull(companion, "Companion interest transfer is created")
                val wiseInterest =
                    databaseComponent.accountRepository
                        .getAllAccounts()
                        .first()
                        .single { it.name == "Wise Interest" }
                assertEquals(wiseInterest.id, companion.sourceAccountId)
                assertEquals(wiseEur, companion.targetAccountId)
                assertEquals(feeTimestamp.toEpochMilliseconds(), companion.timestamp.toEpochMilliseconds())
                assertEquals("EUR", companion.amount.asset.code)
                assertTrue(companion.amount.hasDisplayValue("1.23"))
                assertTrue(
                    databaseComponent.transactionRepository
                        .getPendingManualEntries("Interest earned", "interest")
                        .first()
                        .isEmpty(),
                    "No assets fee is missing its companion any more",
                )
            }
        }
    }
}

/**
 * Simple DatabaseManager wrapper that only overrides getDefaultLocation.
 */
private class ManualEntriesTestDatabaseManager(
    private val databaseManager: DatabaseManager,
    private val testLocation: DbLocation,
) : DatabaseManager by databaseManager {
    override fun getDefaultLocation(): DbLocation = testLocation
}
