package com.moneymanager.ui.screens.payslips

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

class PayScreensTest {
    private val changes = MutableStateFlow("0")

    private fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val pages =
                    PayPages(ledger, { LocalDate(2026, 12, 20) }) {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }
                runComposeUiTest {
                    setContent {
                        AppFrame(
                            listOf(PayScreens(pages, WhyPages(ledger) { Instant.fromEpochSeconds(0).onTestDevice() })),
                            Place.PAY,
                            changes = changes,
                        )
                    }
                    waitForText("To check")
                    test()
                }
            }
        }
    }

    @Test
    fun `the missing month is filled in from the payslip before it and saved`() =
        app {
            click("Missing")
            click("Fill it in")
            waitForText("Started from")
            waitForText("Preview")
            onAllNodes(hasText("Preview") and hasClickAction()).onFirst().performScrollTo().performClick()
            waitForText("1 payment will change")
            onAllNodes(hasText("Fill in a payslip") and hasClickAction()).onLast().performClick()
            // The frame reads pages again when the ledger says that it changed.
            waitForText("To check")
            changes.value = "1"
            waitForText("Nothing to check")
        }

    @Test
    fun `everything lists the payslips and one opens with its earnings`() =
        app {
            click("Everything")
            click("month 12")
            waitForText("Earnings")
            waitForText("Deductions")
        }

    @Test
    fun `the year page compares the P60 with its payslips`() =
        app {
            click("The year")
            waitForText("differs")
        }
}
