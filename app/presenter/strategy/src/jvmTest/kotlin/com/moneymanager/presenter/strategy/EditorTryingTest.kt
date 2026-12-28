package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.pdf.testing.PdfText
import com.moneymanager.pdf.testing.minimalPdf
import com.moneymanager.query.SourceQueries
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val CSV_STRATEGY =
    """
    { "name": "Example Bank CSV",
      "recognise": { "kind": "csv", "columns": ["Date", "Name", "Amount"] },
      "rules": [{ "then": {
          "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"] },
          "description": "{Name}",
          "lines": {
            "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "{Amount}" },
            "other": { "is": "claimed", "account": { "name": "{Name}" }, "amount": "-{Amount}" }
          }
      } }] }
    """

private const val SQLITE_STRATEGY =
    """
    { "name": "Example Ledger",
      "recognise": { "kind": "sqlite", "tables": ["payments"] },
      "query": "SELECT id AS payment, date, payee, amount FROM payments ORDER BY date",
      "rules": [{ "then": {
          "time": { "read": "{date}", "formats": ["yyyy-MM-dd"] },
          "description": "{payee}",
          "lines": {
            "own": { "is": "own", "account": { "name": "Current" }, "asset": { "currency": "GBP" }, "amount": "{amount}" },
            "other": { "is": "claimed", "account": { "name": "{payee}" }, "amount": "-{amount}" }
          }
      } }] }
    """

private const val PDF_STRATEGY =
    """
    { "name": "Example PDF",
      "recognise": { "kind": "pdf", "columns": ["Date"] },
      "text": [{ "then": { "capture": "^(?<Date>\\d{2}/\\d{2}/\\d{4})", "row": "new" } }] }
    """

private const val LARGE = 40_000

class EditorTryingTest {
    private suspend fun EditorSession.settled(until: (EditorState) -> Boolean = { true }): EditorState =
        withTimeout(60.seconds) { state.first { it.loaded && it.readingRows == null && until(it) } }

    private fun editing(
        strategy: String,
        name: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        test: suspend (Ledger, EditorSession) -> Unit,
    ) = runBlocking {
        withTestLedger { ledger ->
            StrategyFiles(ledger.database).add(strategy)
            val pages = EditorPages(ledger, TEST_STAMP)
            test(ledger, EditorSession(pages, name, null, CoroutineScope(Dispatchers.Unconfined), dispatcher))
        }
    }

    @Test
    fun `an account typed to try a file with shows what it would add and nothing is saved`() =
        editing(CSV_STRATEGY, "Example Bank CSV") { ledger, session ->
            session.settled()
            session.chooseFile("example.csv", "Date,Name,Amount\n30/06/2026,Corner Shop,-8.40".encodeToByteArray())
            val opened = session.settled { it.reading != null }
            assertTrue(opened.asksAccount)

            session.tryAccount("Current")
            val tried = session.settled()
            val detail = assertNotNull(tried.reading?.detail(assertNotNull(tried.chosenRow)))
            assertTrue(detail.parts.any { it.label == "Current, this account" })

            session.checking.wouldAdd(assertNotNull(session.added))
            val shown = session.settled { !it.workingOut }

            assertNull(shown.notice)
            assertEquals(1, assertNotNull(shown.wouldAdd).differences.size)
            assertEquals(emptyList(), SourceQueries(ledger.database).listing().sources)
        }

    @Test
    fun `a stopped reading of a large file says how far it got and a change reads it all`() {
        val rows = (1..LARGE).joinToString("\n") { "30/06/2026,Shop $it,-8.40" }
        editing(CSV_STRATEGY, "Example Bank CSV", Dispatchers.Default) { _, session ->
            session.settled()
            var said: String? = null
            // Unconfined, so it is stopped on the thread that reads, before the next row.
            val stopper =
                CoroutineScope(Dispatchers.Unconfined).launch {
                    val reading = session.state.first { (it.readingRows ?: 0) > 0 }
                    said = reading.readingSays
                    session.stopReading()
                }

            session.chooseFile("large.csv", "Date,Name,Amount\n$rows".encodeToByteArray())
            withTimeout(60.seconds) { stopper.join() }

            assertEquals("Reading… 500 of 40,000 rows", said)
            val stopped = session.settled()
            assertEquals("Stopped after 500 rows. Any change reads it again.", stopped.sampleProblem)
            assertNull(stopped.reading)

            session.change { it.copy(institution = "Example Bank") }
            val read = session.settled { it.reading != null }
            assertEquals(LARGE, read.reading?.rows?.size)
            assertNull(read.sampleProblem)
        }
    }

    @Test
    fun `the tables of a SQLite file are shown and rows that name none are counted`() =
        editing(SQLITE_STRATEGY, "Example Ledger") { _, session ->
            session.settled()
            session.chooseFile(
                "ledger.sqlite",
                sqliteFile(
                    "CREATE TABLE payments(id TEXT, date TEXT, payee TEXT, amount TEXT)",
                    "CREATE TABLE notes(payment TEXT, note TEXT)",
                    "INSERT INTO payments VALUES ('a','2026-06-30','Corner Shop','-8.40'), ('b','2026-07-01','Cafe','-3.00')",
                ),
            )
            val opened = session.settled { it.reading != null }

            assertEquals(listOf("notes", "payments"), opened.tables.map { it.name }.sorted())
            val payments = opened.tables.single { it.name == "payments" }
            assertEquals(listOf("id", "date", "payee", "amount"), payments.columns)
            assertEquals(2, payments.rows.size)
            assertEquals(listOf("payment", "date", "payee", "amount"), opened.reading?.columns)
            assertEquals("2 rows: 2 records. Every row is read.", opened.reading?.verdict)

            session.change { it.copy(rowsFrom = mapOf("payments" to listOf(mapOf("id" to Value.Text("{payment}"))))) }
            assertEquals(emptyMap(), session.settled().unnamed)
            session.change { it.copy(rowsFrom = mapOf("payments" to listOf(mapOf("id" to Value.Text("{nothing}"))))) }
            assertEquals(mapOf("payments" to 2), session.settled().unnamed)
        }

    @Test
    fun `the rows of a new query are shown while the rules are not written yet`() =
        runBlocking {
            withTestLedger { ledger ->
                val pages = EditorPages(ledger, TEST_STAMP)
                val ledgerFile =
                    sqliteFile("CREATE TABLE payments(id TEXT, payee TEXT)", "INSERT INTO payments VALUES ('a', 'Corner Shop')")
                pages.offer("Example ledger", SourceFile("example.sqlite", ledgerFile))
                val scope = CoroutineScope(Dispatchers.Unconfined)
                val session = EditorSession(pages, "Example ledger", null, scope, Dispatchers.Unconfined)
                session.settled { it.reading != null }

                session.change { it.copy(query = "SELECT id, payee AS Name FROM payments") }

                val read = session.settled { state -> state.reading?.rows?.isNotEmpty() == true }
                assertTrue(read.toFix > 0)
                assertFalse(read.stale)
            }
        }

    @Test
    fun `a new strategy for a PDF shows its lines before it has any rules`() =
        runBlocking {
            withTestLedger { ledger ->
                val pages = EditorPages(ledger, TEST_STAMP)
                val pdf = minimalPdf(PdfText(72, 700, "30/06/2026 Corner Shop 8.40"))
                pages.offer("Example statement", SourceFile("example.pdf", pdf))
                val scope = CoroutineScope(Dispatchers.Unconfined)
                val session = EditorSession(pages, "Example statement", null, scope, Dispatchers.Unconfined)

                val opened = session.settled { it.reading != null }

                assertTrue(opened.toFix > 0)
                assertEquals(listOf("30/06/2026 Corner Shop 8.40"), opened.reading?.lines?.map { it.text })
                assertFalse(opened.stale)
            }
        }

    @Test
    fun `each line of a PDF says where it is on its page`() =
        editing(PDF_STRATEGY, "Example PDF") { _, session ->
            session.settled()
            val pdf = minimalPdf(PdfText(72, 700, "30/06/2026 Corner Shop 8.40"), PdfText(72, 650, "01/07/2026 Cafe 3.00"))
            session.chooseFile("example.pdf", pdf)
            val lines = assertNotNull(session.settled { it.reading != null }.reading).lines

            assertEquals(2, lines.size)
            val [first, second] = lines.map { assertNotNull(it.box) }
            assertTrue(first.top < second.top)
        }
}

private fun sqliteFile(vararg statements: String): ByteArray {
    val path = Files.createTempFile("editor", ".sqlite")
    try {
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement -> statements.forEach { statement.execute(it) } }
        }
        return path.readBytes()
    } finally {
        Files.delete(path)
    }
}
