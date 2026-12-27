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
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.credentialvault.testing.unlockedCredentialVault
import com.moneymanager.csvimporter.FolderScanner
import com.moneymanager.csvimporter.HttpTransport
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.keptFile
import com.moneymanager.importer.keep
import com.moneymanager.importfilesource.ImportFileSource
import com.moneymanager.pdf.testing.PdfText
import com.moneymanager.pdf.testing.minimalPdf
import com.moneymanager.presenter.imports.Outside
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.pay.PayPages
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.TEST_DEVICE
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.testLedgers
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.screens.importdirectory.SourceScreens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

// An invented scan that no strategy reads.
private val SCAN =
    minimalPdf(
        PdfText(40, 700, "Payslip   Example Widgets Limited"),
        PdfText(40, 670, "Pay Day 18/12/2026"),
        PdfText(40, 640, "S4lary   1O00.O0"),
    )

private val noFolders: suspend (String) -> ImportFileSource = { error("No folders") }

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performClick()
}

class TypeFileScreensTest {
    @Test
    fun `a file that nothing reads is typed in the form of pay and saved against it`() =
        runBlocking {
            val ledgers = testLedgers()
            val ledger = ledgers.store.open(ledgers.location)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                generateSampleData(ledger.database, SampleSize(0), seed = 1, now = NOW)
                ledger.database.keep(listOf(keptFile(SourceFile("scan.pdf", SCAN), NOW)))
                val vault: CredentialVault = unlockedCredentialVault()
                val runs =
                    Runs(
                        ledger,
                        { TEST_DEVICE },
                        TaskManager(scope),
                        Outside(vault, { HttpTransport { error("No server in this test") } }) { device ->
                            FolderScanner(ledger.database, noFolders, noFolders, device)
                        },
                    )
                var later = 0L
                val pay =
                    PayPages(ledger, { LocalDate(2026, 12, 20) }) {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }
                val screens =
                    listOf(
                        SourceScreens(SourcePages(ledger.database) { TEST_DEVICE }, runs, vault),
                        PayScreens(pay, WhyPages(ledger) { Instant.fromEpochSeconds(0).onTestDevice() }),
                    )
                runComposeUiTest {
                    setContent { AppFrame(screens, changes = ledger.marks()) }
                    onAllNodesWithText("Sources").onFirst().performClick()
                    click("scan.pdf")
                    waitForText("Nothing recognises this file")
                    click("Type it as a payslip or P60")
                    waitForText("Type this payslip")
                    waitForText("18 December 2026")
                    waitForText("scan.pdf · 1 of 1")

                    click("P60")
                    waitForText("Type this P60")
                    click("Payslip")
                    waitForText("Type this payslip")
                    waitForText("Preview")

                    onAllNodes(hasText("Preview") and hasClickAction()).onFirst().performScrollTo().performClick()
                    waitForText("will be added")
                    onAllNodes(hasText("Type this payslip") and hasClickAction()).onLast().performClick()
                    waitForText("Every row was read")
                    waitForText("Typed by hand: page 1")
                }
            } finally {
                scope.cancel()
                ledger.close()
                ledgers.delete()
            }
        }
}
