package com.moneymanager.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.builtin.UkPayslipStrategies
import com.moneymanager.database.di.toAppServices
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.importengineapi.createCsvStrategy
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
import kotlin.time.Clock

/** Each list's audit button opens that item's audit history inside the app. */
@OptIn(ExperimentalTestApi::class)
class AuditNavigationTest : DbTest() {
    @BeforeTest
    fun openDatabase() = runTest { openTestDatabase() }

    private fun openApp(
        test: ComposeUiTest,
        start: Screen,
    ) {
        val services = repositories.toAppServices(repositories.importEngine)
        runBlocking {
            repositories.settingsRepository.setSetupWizardCompleted(true)
            repositories.settingsRepository.setDefaultCurrencyId(
                repositories.currencyRepository
                    .getAllCurrencies()
                    .first()
                    .first()
                    .id,
            )
        }
        val uiState = UiStateStore(MemoryLocalSettings()).apply { put("lastScreen", Screen.serializer(), start) }
        test.setContent {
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

    private fun openFirstAudit(
        test: ComposeUiTest,
        title: String,
    ) {
        // The currency and category lists mark their audit buttons with a clipboard.
        test.waitUntilAtLeastOneExists(hasTextExactly("📋"), timeoutMillis = 20_000)
        test.onAllNodes(hasTextExactly("📋")).onFirst().performClick()
        test.waitUntilAtLeastOneExists(hasText(title, substring = true), timeoutMillis = 20_000)
    }

    @Test
    fun aCurrencysAuditButtonOpensItsHistory() {
        runMoneyManagerComposeUiTest {
            openApp(this, Screen.Currencies)
            openFirstAudit(this, "Currency Audit:")
        }
    }

    @Test
    fun aCategorysAuditButtonOpensItsHistory() {
        runMoneyManagerComposeUiTest {
            openApp(this, Screen.Categories)
            openFirstAudit(this, "Category Audit:")
        }
    }

    @Test
    fun aCsvStrategysAuditButtonOpensItsHistory() {
        runMoneyManagerComposeUiTest {
            runBlocking {
                val gbp =
                    repositories.currencyRepository
                        .getAllCurrencies()
                        .first()
                        .first { it.code == "GBP" }
                repositories.importEngine.createCsvStrategy(UkPayslipStrategies.buildUkPayslipStrategy(Clock.System.now(), gbp.id))
            }
            openApp(this, Screen.CsvStrategies)
            waitUntilAtLeastOneExists(hasContentDescription("View audit history"), timeoutMillis = 20_000)
            onAllNodes(hasContentDescription("View audit history")).onFirst().performClick()
            waitUntilAtLeastOneExists(hasText("CSV Strategy Audit:", substring = true), timeoutMillis = 20_000)
        }
    }
}
