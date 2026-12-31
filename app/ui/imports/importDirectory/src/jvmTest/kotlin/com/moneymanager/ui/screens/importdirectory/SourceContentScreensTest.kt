package com.moneymanager.ui.screens.importdirectory

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.StrategyJson
import com.moneymanager.csvimporter.readFile
import com.moneymanager.database.Ledger
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importer.applyRequest
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.ContentView
import com.moneymanager.presenter.imports.ListState
import com.moneymanager.presenter.imports.RunState
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourceFilter
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.SourceRequestRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.query.SourceKind
import com.moneymanager.query.SourceState
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.di.unlockedVault
import com.moneymanager.test.di.withTestGraph
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.foundation.AppFrame
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")
private const val NEW_LINE = "\n"

/** A one page PDF with [lines], written out by hand. */
private fun pdf(lines: List<String>): ByteArray {
    val content =
        lines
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
    val offsets = objects.mapIndexed { index, body -> out.length.also { add("${index + 1} 0 obj", body, "endobj") } }
    val table = out.length
    add("xref", "0 ${objects.size + 1}", "0000000000 65535 f ")
    for (offset in offsets) add("${offset.toString().padStart(10, '0')} 00000 n ")
    add("trailer", "<< /Size ${objects.size + 1} /Root 1 0 R >>", "startxref", "$table", "%%EOF")
    return out.toString().encodeToByteArray()
}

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

private val LINES = listOf("Example Card statement", "01/05/2026    Corner Shop    12.50")

/** Reads [file] with the card strategy and saves it, as confirming its report does. */
private suspend fun Shown.add(file: SourceFile) {
    generateSampleData(ledger.database, SampleSize(0), seed = 1, now = NOW)
    StrategyFiles(ledger.database).add(STRATEGY)
    val reading = readFile(file, NOW, listOf(StrategyJson.read(STRATEGY)))
    check(reading is FileReading.Read) { reading.toString() }
    ledger.database.applyRequest(ImportRequest(listOf(reading.file), time = NOW.onTestDevice()))
}

private suspend fun database(): ByteArray {
    val file = withContext(Dispatchers.IO) { File.createTempFile("source", ".db") }
    try {
        file.delete()
        JdbcSqliteDriver("jdbc:sqlite:${file.path}").use { driver ->
            driver.execute(null, "CREATE TABLE coins (name TEXT, held TEXT)", 0).await()
            driver.execute(null, "INSERT INTO coins VALUES ('Pebble', '12')", 0).await()
        }
        return file.readBytes()
    } finally {
        file.delete()
    }
}

private fun ComposeUiTest.waitForText(text: String) =
    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

/** The list of the pane that is opened, which is the last to be scrolled. */
private fun ComposeUiTest.detail() = onAllNodes(hasScrollToNodeAction()).onLast()

/** A list that leads to one page. */
private class Leading(
    private val to: PageRef,
) : Screens {
    override fun list(place: Place): PaneContent = { PageColumn { TextAction(PageAction("Open it") { open(to) }) } }
}

private class Shown(
    val ledger: Ledger,
    val pages: SourcePages,
    val runs: Runs,
)

private fun shown(
    filter: SourceFilter = SourceFilter(),
    test: suspend ComposeUiTest.(Shown) -> Unit,
) = runBlocking {
    withTestGraph(now = NOW, dispatcher = Dispatchers.Default) {
        val vault = unlockedVault()
        val pages = sources
        val screens = SourceScreens(pages, runs, vault, remembered = filter)
        runComposeUiTest {
            setContent { AppFrame(listOf(screens), changes = ledger.marks()) }
            onAllNodesWithText("Sources").onFirst().performClick()
            test(Shown(ledger, pages, runs))
        }
    }
}

private suspend fun Shown.keep(file: SourceFile) {
    runs.addFiles(listOf(file))
    runs.state.first { it is RunState.Shown || it is RunState.Message }
}

class SourceContentScreensTest {
    @Test
    fun `the pages of a PDF show the page and the text of each line`() =
        shown { app ->
            app.add(SourceFile("card.pdf", pdf(LINES)))
            val added =
                app.pages
                    .list()
                    .sources
                    .single { it.name == "card.pdf" }
            assertEquals(listOf(ContentView.ROWS, ContentView.PAGES), app.pages.views(added.id))
            assertEquals(1, app.pages.pageCount(added.id))
            waitForText("card.pdf")
            onAllNodesWithText("card.pdf").onFirst().performScrollTo().performClick()
            waitForText("Pages")
            waitForText("Read with Card statement")
            onNodeWithText("Remove…").assertExists()
            onNodeWithText("Pages").performClick()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithContentDescription("The page").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("The page").assertExists()
            detail()
                .performScrollToNode(hasText("Corner Shop", substring = true))
            onNodeWithText("Page 1", substring = true).assertExists()
            detail().performScrollToNode(hasText("Larger"))
            onNodeWithText("Larger").performClick()
            waitForText("Smaller")
        }

    @Test
    fun `a PDF that nothing reads shows its pages`() =
        shown { app ->
            app.keep(SourceFile("letter.pdf", pdf(listOf("Dear customer"))))
            waitForText("letter.pdf")
            onAllNodesWithText("letter.pdf").onFirst().performScrollTo().performClick()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithContentDescription("The page").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("No text has been read from it yet", substring = true).assertExists()
        }

    @Test
    fun `a file that nothing reads offers to be read typed or left out`() =
        shown { app ->
            app.keep(SourceFile("letter.pdf", pdf(listOf("Dear customer"))))
            waitForText("letter.pdf")
            onAllNodesWithText("letter.pdf").onFirst().performScrollTo().performClick()
            waitForText("Nothing recognises this file.")
            onNodeWithText("Look for a published strategy").assertExists()
            onNodeWithText("Make a strategy from this file").assertExists()
            onNodeWithText("Read it as…").assertExists()
            onNodeWithText("Type what it says").performClick()
            waitForText("Type what letter.pdf says")
            onNodeWithText("Dear customer").assertExists()
            onNodeWithText("Read it").assertExists()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithContentDescription("The page").fetchSemanticsNodes().isNotEmpty() }
        }

    @Test
    fun `a file is left out from its page`() =
        shown { app ->
            app.keep(SourceFile("letter.pdf", pdf(listOf("Dear customer"))))
            waitForText("letter.pdf")
            onAllNodesWithText("letter.pdf").onFirst().performScrollTo().performClick()
            waitForText("Leave it out")
            onNodeWithText("Leave it out").performClick()
            app.runs.state.first { it is RunState.Message }
            val left =
                app.pages
                    .list()
                    .sources
                    .single { it.name == "letter.pdf" }
            assertEquals(SourceState.REMOVED, left.state)
        }

    @Test
    fun `the tables of a database file are shown as it holds them`() =
        shown { app ->
            app.keep(SourceFile("wallet.db", database()))
            waitForText("wallet.db")
            onAllNodesWithText("wallet.db").onFirst().performClick()
            waitForText("name Pebble")
        }

    @Test
    fun `several sources are chosen and removed together`() =
        shown { app ->
            generateSampleData(app.ledger.database, SampleSize(0), seed = 1, now = NOW)
            waitForText("Choose several")
            onNodeWithText("Choose several").performClick()
            onNodeWithText("All that are shown").performClick()
            waitForText("chosen")
            onNodeWithText("Remove…").performScrollTo().performClick()
            waitForText("What removing them will do")
        }

    @Test
    fun `a download opens to each request with its whole answer`() =
        shown { app ->
            generateSampleData(app.ledger.database, SampleSize(0), seed = 1, now = NOW)
            val download =
                app.pages
                    .list()
                    .sources
                    .first { it.kind == SourceKind.DOWNLOAD }
            val request = app.pages.requests(download.id).first()
            waitForText(download.name)
            onAllNodesWithText(download.name).onLast().performScrollTo().performClick()
            waitForText("Read again")
            waitUntil(timeoutMillis = 30_000) { runCatching { detail().performScrollToNode(hasText("Requests")) }.isSuccess }
            onNodeWithText("Requests").performClick()
            waitUntil(timeoutMillis = 30_000) { runCatching { detail().performScrollToNode(hasText(request.title)) }.isSuccess }
            onAllNodesWithText(request.title).onFirst().performClick()
            waitUntil(timeoutMillis = 30_000) {
                runCatching { detail().performScrollToNode(hasText(request.answer.first())) }.isSuccess
            }
        }

    @Test
    fun `a request opened on its own shows the item and the answer`(): Unit =
        runBlocking {
            withTestGraph(now = NOW, dispatcher = Dispatchers.Default) {
                generateSampleData(ledger.database, SampleSize(0), seed = 1, now = NOW)
                val download = sources.list().sources.first { source -> source.kind == SourceKind.DOWNLOAD }
                val stored =
                    ledger.database.read.downloadsQueries
                        .storedDownloadRequests(download.id)
                        .awaitAsList()
                        .first()
                val request = sources.requests(download.id).first()
                val screens = SourceScreens(sources, runs, unlockedVault())
                runComposeUiTest {
                    val kept = SourceRequestRef(download.id, stored.id, "$.items[0]")
                    setContent { AppFrame(listOf(Leading(kept), screens)) }
                    onNodeWithText("Open it").performClick()
                    waitForText("Response item $.items[0]")
                    detail().performScrollToNode(hasText(request.answer.first()))
                }
                runComposeUiTest {
                    setContent { AppFrame(listOf(Leading(SourceRequestRef(download.id, -1)), screens)) }
                    onNodeWithText("Open it").performClick()
                    waitForText("This request is gone")
                }
            }
        }

    @Test
    fun `the rows of a file are filtered by a column and say what they became`() =
        shown { app ->
            app.add(SourceFile("card.pdf", pdf(LINES)))
            waitForText("card.pdf")
            onAllNodesWithText("card.pdf").onFirst().performScrollTo().performClick()
            waitForText("Export")
            waitForText("Corner Shop")
            onNodeWithText("description").performClick()
            waitForText("Show the rows where description is")
            // The column's values are read after the dialog is up.
            val value = hasText("Corner Shop") and isToggleable()
            waitUntil(timeoutMillis = 30_000) { onAllNodes(value).fetchSemanticsNodes().isNotEmpty() }
            onNode(value).performClick()
            waitForText("description: Corner Shop")
            onNodeWithText("Done").performClick()
            onNodeWithText("description: Corner Shop").performClick()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("description: Corner Shop").fetchSemanticsNodes().isEmpty() }
            onNodeWithText("A payment", substring = true).assertExists()
        }

    @Test
    fun `a download opens to its items with what became of each`() =
        shown { app ->
            generateSampleData(app.ledger.database, SampleSize(0), seed = 1, now = NOW)
            val download =
                app.pages
                    .list()
                    .sources
                    .first { it.kind == SourceKind.DOWNLOAD }
            assertEquals(listOf(ContentView.ITEMS, ContentView.REQUESTS), app.pages.views(download.id))
            waitForText(download.name)
            onAllNodesWithText(download.name).onLast().performScrollTo().performClick()
            waitForText("Export")
            waitUntil(timeoutMillis = 30_000) {
                runCatching { detail().performScrollToNode(hasText("tx_api_1", substring = true)) }.isSuccess
            }
            onNodeWithText("tx_api_1", substring = true).assertExists()
            onNodeWithText("A payment", substring = true).assertExists()
        }

    @Test
    fun `what narrowed the list is shown and can be taken away`() =
        shown(SourceFilter(state = ListState.REMOVED)) { app ->
            app.keep(SourceFile("letter.pdf", pdf(listOf("Dear customer"))))
            waitForText("No source is like that")
            assertEquals(1, onAllNodesWithText("Removed").fetchSemanticsNodes().size)
            onNodeWithText("Removed").performClick()
            waitForText("letter.pdf")
        }
}
