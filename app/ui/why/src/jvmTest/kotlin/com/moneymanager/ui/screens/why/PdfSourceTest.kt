package com.moneymanager.ui.screens.why

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.readFile
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private const val STRATEGY =
    """
    { "name": "Card statement", "recognise": { "kind": "pdf", "columns": ["description"] },
      "text": [
        { "then": { "capture": "^(?<day>\\d\\d/\\d\\d/\\d{4}) +(?<description>.+?) +(?<amount>[\\d.]+)$", "row": "new" } }
      ],
      "rules": [{ "then": { "time": { "read": "{day}", "formats": ["dd/MM/yyyy"] }, "description": "{description}",
        "lines": { "own": { "is": "own", "account": { "name": "Example card" }, "asset": { "currency": "GBP" },
                            "amount": "-{amount}" },
                   "other": { "is": "claimed", "account": { "name": "Example shop" } } } } }] }
    """.trimIndent()

private const val NEW_LINE = "\n"

private val LINES =
    listOf(
        "Example Card statement",
        "01/05/2026    Corner Shop    12.50",
        "02/05/2026    Example Books    8.00",
        "Total    20.50",
    )

/** A one page PDF with [lines], written out by hand. */
private fun cardPdf(): ByteArray {
    val content =
        LINES
            .mapIndexed { index, line -> "BT /F1 12 Tf 72 ${760 - index * 20} Td ($line) Tj ET" }
            .joinToString(NEW_LINE)
    val objects =
        listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
            listOf("<< /Length ${content.length} >>", "stream", content, "endstream").joinToString(NEW_LINE),
            "<< /Type /Font /Subtype /Type1 /BaseFont /Courier >>",
        )
    val out = StringBuilder()

    fun add(vararg added: String) = added.forEach { out.append(it).append(NEW_LINE) }
    add("%PDF-1.4")
    val offsets =
        objects.mapIndexed { index, body ->
            out.length.also { add("${index + 1} 0 obj", body, "endobj") }
        }
    val table = out.length
    add("xref", "0 ${objects.size + 1}", "0000000000 65535 f ")
    for (offset in offsets) add("${offset.toString().padStart(10, '0')} 00000 n ")
    add("trailer", "<< /Size ${objects.size + 1} /Root 1 0 R >>", "startxref", "$table", "%%EOF")
    return out.toString().encodeToByteArray()
}

private class Payment(
    private val id: Long,
) : Screens {
    override fun list(place: Place): PaneContent = { PageColumn { TextAction(PageAction("Open it") { open(TransactionRef(id)) }) } }
}

class PdfSourceTest {
    @Test
    fun `an amount of a PDF leads to its page with the line marked`(): Unit =
        runBlocking {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val before =
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .map { it.transaction_id }
                        .toSet()
                StrategyFiles(database).add(STRATEGY)
                val reading = readFile(SourceFile("card.pdf", cardPdf()), NOW, listOf(StrategyJson.read(STRATEGY)))
                check(reading is FileReading.Read) { reading.toString() }
                database.applyRequest(ImportRequest(listOf(reading.file), time = NOW.onTestDevice()))
                val id =
                    database.read.ledgerQueries
                        .matchedRecords()
                        .awaitAsList()
                        .map { it.transaction_id }
                        .first { it !in before }
                val pages = WhyPages(ledger) { NOW.onTestDevice() }

                runComposeUiTest {
                    setContent { AppFrame(listOf(Payment(id), WhyScreens(pages))) }
                    onNodeWithText("Open it").performClick()
                    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Example card").fetchSemanticsNodes().isNotEmpty() }
                    onAllNodes(opens("Why")).onFirst().performClick()
                    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("●", substring = true).fetchSemanticsNodes().isNotEmpty() }
                    onNode(hasText("card.pdf", substring = true) and hasText("●", substring = true)).performClick()

                    waitUntil(timeoutMillis = 30_000) {
                        onAllNodesWithContentDescription("The page").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithContentDescription("The page").assertExists()
                    onNodeWithText("Page 1", substring = true).assertExists()
                    onAllNodesWithText("The text that was read").onFirst().assertExists()
                }
            }
        }
}
