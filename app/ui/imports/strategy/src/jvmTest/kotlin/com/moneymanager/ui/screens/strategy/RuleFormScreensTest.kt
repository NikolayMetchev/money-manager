package com.moneymanager.ui.screens.strategy

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.readFile
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.StrategyRef
import com.moneymanager.presenter.strategy.EditorPages
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Instant

private const val STRATEGY =
    """
    {
      "name": "Example Bank CSV",
      "recognise": { "kind": "csv", "columns": ["Date", "Name", "Amount"] },
      "rules": [
        { "name": "Everything", "then": {
            "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"] },
            "description": "CARD {Name}",
            "lines": {
              "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "{Amount}" },
              "other": { "is": "claimed", "account": { "name": "{Name}" }, "amount": "-{Amount}" }
            }
        } }
      ]
    }
    """.trimIndent()

private const val FILE =
    """
    Date,Name,Amount
    30/06/2026,Corner Shop,-8.40
    """.trimIndent()

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeUiTest.click(text: String) {
    waitForText(text)
    onAllNodes(hasText(text, substring = true) and hasClickAction()).onFirst().performScrollTo().performClick()
}

class RuleFormScreensTest {
    private fun app(test: ComposeUiTest.() -> Unit) {
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                val now = Instant.parse("2026-12-10T12:00:00Z")
                StrategyFiles(database).add(STRATEGY)
                val file = SourceFile("example.csv", FILE.encodeToByteArray(), AccountRecord(listOf(Fact("Example Bank")), emptyList()))
                val read = readFile(file, now, listOf(StrategyJson.read(STRATEGY))) as FileReading.Read
                database.applyRequest(ImportRequest(listOf(read.file), now.onTestDevice())).requireSaved()
                val editor = StrategyScreens(EditorPages(ledger, TEST_STAMP), CoroutineScope(Dispatchers.Unconfined))
                val screens =
                    object : Screens {
                        override fun list(place: Place): PaneContent? = editor.page(StrategyRef("Example Bank CSV"))

                        override fun page(ref: PageRef) = editor.page(ref)
                    }
                runComposeUiTest {
                    setContent { AppFrame(listOf(screens), Place.SET_UP) }
                    test()
                }
            }
        }
    }

    @Test
    fun `an open rule says what each value gives on the chosen row`() =
        app {
            click("Everything")
            waitForText("Remove rule")
            waitForText("from Name")
            waitForText("money out")
        }

    @Test
    fun `a copy of a rule is opened and removing it leaves no other open`() =
        app {
            click("Everything")
            click("Copy")
            waitForText("Remove rule")
            click("Remove rule")
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Remove rule").fetchSemanticsNodes().isEmpty() }
        }

    @Test
    fun `a rule for rows like one is made from a cell`() =
        app {
            waitUntil(timeoutMillis = 30_000) {
                onAllNodes(hasContentDescription("Use Name")).fetchSemanticsNodes().isNotEmpty()
            }
            onAllNodes(hasContentDescription("Use Name")).onFirst().performScrollTo().performClick()
            waitForText("Add a rule for rows like this")
            onAllNodes(hasText("Add a rule for rows like this") and hasClickAction()).onFirst().performClick()
            waitForText("{Name} is Corner Shop")
        }
}
