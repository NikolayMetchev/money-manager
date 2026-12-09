package com.moneymanager.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.AssetIdSerializer
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewRelationship
import com.moneymanager.domain.model.RelationshipTypeId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.model.TransferId
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.localsettings.MemoryLocalSettings
import com.moneymanager.localsettings.UiStateStore
import com.moneymanager.test.database.DbTest
import com.moneymanager.test.database.createAccount
import com.moneymanager.ui.MoneyManagerApp
import com.moneymanager.ui.foundation.LocalUiStateStore
import com.moneymanager.ui.navigation.Screen
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.nullable
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** A fee badge opens the fee's account on the fee's own currency, where the fee is listed. */
@OptIn(ExperimentalTestApi::class)
class FeeLinkNavigationTest : DbTest() {
    @BeforeTest
    fun openDatabase() = runTest { openTestDatabase() }

    private val baseTime = Instant.fromEpochMilliseconds(1_700_000_000_000)

    @Test
    fun aFeeLinkOpensTheFeesAccountOnTheFeesCurrencyOverTheOneItRemembers() {
        runMoneyManagerComposeUiTest {
            val [bank, gbp] =
                runBlocking {
                    val currencies = repositories.currencyRepository.getAllCurrencies().first()
                    val gbp = currencies.single { it.code == "GBP" }
                    val eur = currencies.single { it.code == "EUR" }
                    repositories.settingsRepository.setSetupWizardCompleted(true)
                    repositories.settingsRepository.setDefaultCurrencyId(gbp.id)

                    suspend fun account(name: String) =
                        repositories.accountRepository.createAccount(Account(id = AccountId(0), name = name, openingDate = baseTime))
                    val bank = account("Bank")
                    val shop = account("Shop")
                    val payee = account("Payee")
                    val fees = account("Bank Fees")

                    fun transfer(
                        id: Long,
                        hour: Int,
                        description: String,
                        to: AccountId,
                        amount: Money,
                    ) = Transfer(
                        id = TransferId(id),
                        timestamp = baseTime + hour.hours,
                        description = description,
                        sourceAccountId = bank,
                        targetAccountId = to,
                        amount = amount,
                    )
                    // The bank was last viewed in pounds, and holds far more pound payments than one page; the payment and its fee are
                    // older, in euros. The payee holds pounds too, like the bank.
                    val transfers =
                        listOf(
                            transfer(-1, 1, "Gift", payee, Money(10_000, eur)),
                            transfer(-2, 1, "Transfer charge", fees, Money(200, eur)),
                            transfer(-3, 1, "Loan", payee, Money(5_000, gbp)),
                        ) + (1..300).map { transfer(-3L - it, 1 + it, "Groceries $it", shop, Money(1_000, gbp)) }
                    repositories.transactionRepository.importTransfers(
                        transfers = transfers,
                        newAttributes = emptyMap(),
                        newRelationships =
                            mapOf(
                                TransferId(-1) to
                                    listOf(NewRelationship(TransferId(-2), RelationshipTypeId(WellKnownIds.FEE_RELATIONSHIP_TYPE_ID))),
                            ),
                        sources = List(transfers.size) { Source.SampleGenerator },
                        updates = emptyList(),
                        updateSources = emptyList(),
                    )
                    repositories.maintenanceService.fullRefreshMaterializedViews()
                    bank to gbp.id
                }

            val services = repositories.toAppServices(repositories.importEngine)
            val uiState =
                UiStateStore(MemoryLocalSettings()).apply {
                    put("lastScreen", Screen.serializer(), Screen.Accounts())
                    put("transactions.asset.${bank.id}", AssetIdSerializer.nullable, gbp)
                }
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

            // Open the payee on its euros (the accounts list holds Bank, Bank Fees and then Payee in euros), so the fee's
            // link asks the bank for the same currency the page already shows.
            waitUntil(timeoutMillis = 20_000) { shown(hasTextExactly("Payee")) }
            onAllNodes(hasTextExactly("EUR"), useUnmergedTree = true).onLast().performClick()
            waitForIdle()
            clickOnceShown(hasTextExactly("Has fee"))
            waitUntil(timeoutMillis = 20_000) { shown(hasTextExactly("Transfer charge")) }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.shown(matcher: SemanticsMatcher): Boolean =
    onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.clickOnceShown(matcher: SemanticsMatcher) {
    waitUntil(timeoutMillis = 20_000) { shown(matcher) }
    onAllNodes(matcher, useUnmergedTree = true)[0].performClick()
    waitForIdle()
}
