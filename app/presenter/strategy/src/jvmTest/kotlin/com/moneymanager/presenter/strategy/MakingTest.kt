package com.moneymanager.presenter.strategy

import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.csvimporter.keptFile
import com.moneymanager.database.sql.MoneyManagerDatabase
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.importer.keep
import com.moneymanager.query.SourceQueries
import com.moneymanager.strategycatalog.StrategyFiles
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val TABLE =
    """
    Date,Name,Amount,Currency
    30/06/2026,Corner Shop,-8.40,GBP
    28/06/2026,Baker,-3.10,GBP
    """.trimIndent()

private const val WIDER =
    """
    Date,Name,Amount,Notes
    30/06/2026,Corner Shop,-8.40,weekly
    """.trimIndent()

private const val EXAMPLE =
    """
    {
      "name": "Example Bank CSV",
      "recognise": { "kind": "csv", "columns": ["Date", "Name", "Amount"] },
      "rules": [
        { "then": {
            "time": { "read": "{Date}", "formats": ["dd/MM/yyyy"] },
            "description": "{Name}",
            "lines": {
              "own": { "is": "own", "account": "chosen", "asset": { "currency": "GBP" }, "amount": "{Amount}" }
            }
        } }
      ]
    }
    """.trimIndent()

private fun making(test: suspend (EditorPages, MoneyManagerDatabase) -> Unit) =
    runBlocking {
        withTestLedger { ledger ->
            val database = ledger.database
            test(EditorPages(ledger, TEST_STAMP), database)
        }
    }

private suspend fun open(
    pages: EditorPages,
    name: String,
    source: Long? = null,
    allowColumns: Boolean = false,
    tried: Boolean = true,
): EditorState {
    val session =
        EditorSession(pages, name, source, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, allowColumns)
    return withTimeout(30.seconds) {
        session.state.first { it.loaded && it.readingRows == null && (it.reading != null || it.sampleProblem != null || !tried) }
    }
}

private fun file(
    name: String,
    text: String,
) = SourceFile(name, text.encodeToByteArray())

private suspend fun MoneyManagerDatabase.keepUnread(file: SourceFile): Long {
    keep(listOf(keptFile(file, Instant.parse("2026-12-01T00:00:00Z"))))
    return SourceQueries(this)
        .listing()
        .sources
        .single { it.name == file.name }
        .id
}

class MakingTest {
    @Test
    fun `a new strategy must have every column of the file that it was made from and fits it`() =
        making { pages, _ ->
            pages.offer("Example", file("example.csv", TABLE))
            val state = open(pages, "Example")
            val draft = assertNotNull(state.draft)
            assertEquals(listOf("Date", "Name", "Amount", "Currency"), draft.recognise?.columns)
            assertEquals(true, state.new)
            assertEquals(true, state.fits)
            assertEquals("2 rows: 2 records. Every row is read.", state.reading?.verdict)
            assertTrue(state.notes.contains("\"Date\" was taken as the date."))
            assertTrue(state.canSave)
        }

    @Test
    fun `a rule that reads the files name does not make it a column that the file must have`() =
        making { pages, _ ->
            pages.offer("Example", file("example.csv", TABLE))
            val session =
                EditorSession(pages, "Example", null, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
            withTimeout(30.seconds) { session.state.first { it.reading != null } }
            session.change { strategy ->
                val rule = strategy.rules.single()
                strategy.changed(
                    RuleList.Records,
                    RuleChange.Replace(0, rule.copy(then = rule.then.copy(description = Value.Text("{@file} {Name}")))),
                )
            }
            val state = withTimeout(30.seconds) { session.state.first { it.readingRows == null && it.changes != null } }
            assertEquals(true, state.fits)
            assertEquals(listOf("Date", "Name", "Amount", "Currency"), state.draft?.recognise?.columns)
            assertEquals(emptyList(), state.problems)
        }

    @Test
    fun `a file that nothing recognises is proposed a strategy from its page`() =
        making { pages, database ->
            val source = database.keepUnread(file("example-june.csv", TABLE))
            val state = open(pages, "Example", source)
            assertEquals("example-june.csv", state.sample)
            assertEquals("2 rows: 2 records. Every row is read.", state.reading?.verdict)
            assertEquals(true, state.new)
        }

    @Test
    fun `the new columns of a file are added to May have and nothing else changes`() =
        making { pages, database ->
            StrategyFiles(database).add(EXAMPLE)
            pages.offer("Example Bank CSV", file("may.csv", WIDER))
            val state = open(pages, "Example Bank CSV", allowColumns = true)
            assertEquals(listOf("Notes"), state.draft?.recognise?.optional)
            assertEquals(state.saved?.rules, state.draft?.rules)
            assertEquals(true, state.fits)
            assertTrue(state.canSave)
            assertTrue(state.notes.single().contains("Notes"))
        }

    @Test
    fun `a strategy that only lacks columns is named as one that would read the file`() =
        making { pages, database ->
            StrategyFiles(database).add(EXAMPLE)
            assertEquals(listOf("Example Bank CSV"), pages.nearlyRead(file("may.csv", WIDER)))
        }

    @Test
    fun `a near strategy is copied and said to be`() =
        making { pages, database ->
            StrategyFiles(database).add(EXAMPLE)
            pages.offer("Other", file("may.csv", WIDER))
            val state = open(pages, "Other")
            assertEquals("Other", state.draft?.name)
            assertTrue(state.notes.single().startsWith("Started from a copy of Example Bank CSV"))
            assertEquals(listOf("Date", "Name", "Amount", "Notes"), state.draft?.recognise?.columns)
        }

    @Test
    fun `a QIF file gives a strategy that has every one of its columns`() =
        making { pages, _ ->
            val qif = listOf("!Type:Bank", "D30/06/2026", "T-8.40", "PCorner Shop", "^").joinToString("\n", postfix = "\n")
            pages.offer("Example", file("example.qif", qif))
            val state = open(pages, "Example")
            assertEquals(FileKind.QIF, state.draft?.recognise?.kind)
            assertEquals(state.reading?.columns, state.draft?.recognise?.columns)
            assertEquals(true, state.fits)
        }

    @Test
    fun `an API starts with its server and one request`() =
        making { pages, _ ->
            pages.offerApi("Example API")
            val state = open(pages, "Example API", tried = false)
            assertEquals(1, state.draft?.requests?.size)
            assertEquals("", state.draft?.api?.url)
        }
}
