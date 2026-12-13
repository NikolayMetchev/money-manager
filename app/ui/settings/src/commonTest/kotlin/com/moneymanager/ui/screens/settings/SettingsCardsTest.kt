@file:OptIn(ExperimentalTestApi::class)

package com.moneymanager.ui.screens.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.CryptoCatalogRefresher
import com.moneymanager.domain.model.Currency
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

private const val TIMEOUT_MS = 10_000L

/** The Settings cards that run a job: each reports how it went, and a failure says why. */
class SettingsCardsTest {
    private fun ComposeUiTest.show(content: @Composable () -> Unit) {
        setContent { MaterialTheme { ProvideSchemaAwareScope { content() } } }
    }

    private fun ComposeUiTest.click(text: String) {
        waitUntilAtLeastOneExists(hasText(text), timeoutMillis = TIMEOUT_MS)
        onNodeWithText(text).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.await(text: String) {
        waitUntilAtLeastOneExists(hasText(text, substring = true), timeoutMillis = TIMEOUT_MS)
    }

    @Test
    fun maintenanceOperationsShowHowLongTheyTook() {
        val maintenance: Maintenance =
            mock {
                everySuspend { reindex() } returns 1.seconds
                everySuspend { vacuum() } returns 2.seconds
                everySuspend { analyze() } returns 3.seconds
                everySuspend { refreshMaterializedViews() } returns 4.seconds
                everySuspend { fullRefreshMaterializedViews() } returns 5.seconds
            }
        var breakdownOpened = false
        runMoneyManagerComposeUiTest {
            show { MaintenanceCard(maintenance, showSizeBreakdown = true, onShowDbSizeBreakdown = { breakdownOpened = true }) }

            click("REINDEX")
            await("1 second")
            click("VACUUM")
            await("2 seconds")
            click("ANALYZE")
            await("3 seconds")
            click("Incremental Refresh")
            await("4 seconds")
            click("Full Refresh")
            await("5 seconds")
            click("Database size breakdown…")
            waitUntil(timeoutMillis = TIMEOUT_MS) { breakdownOpened }
        }
    }

    @Test
    fun maintenanceFailuresSayWhichOperationFailed() {
        val maintenance: Maintenance =
            mock {
                everySuspend { vacuum() } calls { error("disk full") }
                everySuspend { refreshMaterializedViews() } calls { error("locked") }
                everySuspend { fullRefreshMaterializedViews() } calls { error("busy") }
            }
        runMoneyManagerComposeUiTest {
            show { MaintenanceCard(maintenance, showSizeBreakdown = false, onShowDbSizeBreakdown = {}) }

            click("VACUUM")
            await("VACUUM failed: disk full")
            click("Incremental Refresh")
            await("Incremental refresh failed: locked")
            click("Full Refresh")
            await("Full refresh failed: busy")
        }
    }

    @Test
    fun updatingTheCryptoListReportsTheCountThenTheFailure() {
        var refreshes = 0
        val refresher: CryptoCatalogRefresher =
            mock {
                everySuspend { refresh() } calls {
                    refreshes++
                    if (refreshes == 1) 12 else error("offline")
                }
            }
        runMoneyManagerComposeUiTest {
            show { CryptoCatalogCard(refresher) }

            click("Update crypto list")
            await("Updated crypto list (12 entries).")
            click("Update crypto list")
            await("Failed to update crypto list: offline")
        }
    }

    @Test
    fun sampleDataIsGeneratedOnlyAfterTheWarningAndAFailureIsShown() {
        val release = CompletableDeferred<Unit>()
        val engine: ImportEngine =
            mock {
                every { writeVersion } returns MutableStateFlow(0L)
                everySuspend { import(any(), any(), any()) } calls {
                    release.await()
                    error("read only")
                }
            }
        val currencies: CurrencyReadRepository =
            mock {
                every { getAllCurrencies() } returns
                    flowOf(listOf(Currency(id = CurrencyId(1), code = "GBP", name = "Pound", scaleFactor = 100)))
            }
        val maintenance: Maintenance = mock()
        runMoneyManagerComposeUiTest {
            show {
                CompositionLocalProvider(LocalImportEngine provides engine) { SampleDataCard(currencies, maintenance) }
            }

            click("Generate Sample Data")
            click("Cancel")
            waitUntilDoesNotExist(hasText("Generate Sample Data?"), timeoutMillis = TIMEOUT_MS)
            waitForIdle()

            click("Generate Sample Data")
            onNodeWithText("Generate").performClick()
            await("Generating Sample Data")
            await("% complete")
            release.complete(Unit)
            await("Failed to generate sample data")
            waitUntilDoesNotExist(hasText("Generating Sample Data"), timeoutMillis = TIMEOUT_MS)
            waitForIdle()
        }
    }
}
