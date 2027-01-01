package com.moneymanager.presenter.history

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetRecord
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.ImportBatch
import com.moneymanager.domain.model.ImportLine
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.Place
import com.moneymanager.domain.model.Reading
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.Standing
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.requireSaved
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.query.ChangeFilter
import com.moneymanager.query.ChangeQueries
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.read.testReads
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-10T12:00:00Z")

private fun line(
    account: String,
    amount: String,
    standing: Standing,
    row: Int,
) = ImportLine(
    standing,
    LineAccount.Reported(AccountRecord(listOf(Fact(account)), emptyList())),
    AssetRecord(identifiers = listOf(Fact(AssetIdentifier.CurrencyCode("GBP")))),
    BigDecimal(amount),
    setOf(SourceRow(0, row)),
    listOf(Place.Cell(0, row, 0)),
)

/** A file of payments out of Current, each on a date to someone. */
private fun file(
    name: String,
    vararg payments: Pair<String, String>,
): FileBatch {
    val records =
        payments.mapIndexed { index, [date, payee] ->
            val row = index + 1
            ImportRecord(
                EventTime.DateOnly(LocalDate.parse(date)),
                "Paid $payee",
                lines = listOf(line("Current", "-10", Standing.Own, row), line(payee, "10", Standing.Claimed, row)),
            )
        }
    val batch = ImportBatch(SourceKey(name), producedAt = NOW, reading = Reading(name), records = records)
    return FileBatch(name, records.indices.associate { SourceRow(0, it + 1) to listOf(name) }, batch, name.encodeToByteArray())
}

private class History(
    ledger: Ledger,
) {
    val database = ledger.database
    private var later = 0L
    val list = HistoryPages(database)
    val changes = ChangePages(ledger, ::stamp)

    private fun stamp() = Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()

    suspend fun add(vararg files: FileBatch) {
        database.applyRequest(ImportRequest(files.toList(), stamp())).requireSaved()
    }

    suspend fun save(
        decisions: List<RequestDecision> = emptyList(),
        edits: List<Edit> = emptyList(),
        sources: Map<String, SourceChange> = emptyMap(),
    ) {
        val request =
            ImportRequest(
                time = stamp(),
                decisions = decisions,
                edits = edits,
                sourceChanges = sources.mapKeys { SourceKey(it.key) },
            )
        database.applyRequest(request).requireSaved()
    }

    suspend fun records(): List<Long> =
        database.read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.record_id }
            .sorted()

    suspend fun account(name: String): Long =
        database.testReads.entityReadsQueries
            .findEntityNames("ACCOUNT", name.lowercase())
            .awaitAsOne()

    suspend fun newest(): Long =
        ChangeQueries(database)
            .before(ChangeFilter(), 1)
            .single()
            .id

    suspend fun titles(settings: HistorySettings = HistorySettings()): List<String> =
        list.list(settings, 50).rows.map {
            when (it) {
                is HistoryRow.One -> it.line.title
                is HistoryRow.Fold -> it.title
            }
        }
}

private fun history(test: suspend History.() -> Unit) =
    runTest {
        withTestLedger { History(it).test() }
    }

class HistoryPagesTest {
    @Test
    fun `each change is a line named after its cause`() =
        history {
            assertTrue(list.list(HistorySettings(), 50).nothingYet)
            add(file("May.csv", "2026-05-02" to "Shop"), file("June.csv", "2026-06-02" to "Cafe"))
            save(edits = listOf(Edit.Rename(account("Current"), "Main account")))
            save(sources = mapOf("May.csv" to SourceChange.REMOVE))
            assertEquals(listOf("May.csv was removed", "You renamed an account", "2 files were added"), titles())
            val abouts = list.list(HistorySettings(), 50).rows.map { (it as HistoryRow.One).line.about }
            assertTrue(abouts[0].startsWith("1 is gone"), abouts[0])
            assertTrue(abouts[1].startsWith("Current → Main account"), abouts[1])
            assertTrue(abouts[2].startsWith("2 new payments"), abouts[2])
            abouts.forEach { assertTrue(Regex("""\d{4}, \d\d:\d\d""").containsMatchIn(it), it) }
        }

    @Test
    fun `alike changes of one day are one line that unfolds`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop", "2026-05-03" to "Cafe"))
            val [first, second] = records()
            save(decisions = listOf(RequestDecision.CorrectDescription(first, "Groceries")))
            save(decisions = listOf(RequestDecision.CorrectDescription(second, "Coffee")))
            val closed = list.list(HistorySettings(), 50)
            val fold = closed.rows.first() as HistoryRow.Fold
            assertEquals("You made 2 changes", fold.title)
            assertEquals(2, closed.rows.size)
            // Both ends of the fold say the year and the time, and the day once where they share it.
            assertTrue(Regex("""\d{4}, \d\d:\d\d""").containsMatchIn(fold.about), fold.about)
            val open = list.list(HistorySettings(), 50, open = fold.changes).rows
            assertEquals(
                listOf("You changed Coffee", "You changed Groceries"),
                open.drop(1).take(2).map { (it as HistoryRow.One).line.title },
            )
        }

    @Test
    fun `what is gone can still be chosen and a change leads to what is still there`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop", "2026-05-03" to "Cafe"))
            val shop = account("Shop")
            val cafe = account("Cafe")
            save(edits = listOf(Edit.Merge(shop, cafe)))
            val choices = list.choices()
            assertEquals(listOf("Shop"), choices.gone.map { it.name })
            assertTrue(choices.accounts.none { it.id == shop })
            assertEquals(2, titles(HistorySettings(entity = shop)).size)
            assertEquals(listOf("Shop"), appliedFilters(HistorySettings(entity = shop), choices).map { it.first })
            val merged = assertNotNull(changes.change(newest()))
            // The page of a merged account is that of the one that stayed.
            val kept: PageRef = AccountRef(shop)
            assertTrue(merged.names.any { it.ref == kept })

            save(edits = listOf(Edit.CreateCategory("Pets")))
            val pets =
                list
                    .choices()
                    .categories
                    .single()
            assertEquals(
                CategoryRef(pets.id),
                assertNotNull(changes.change(newest()))
                    .categories
                    .single()
                    .ref,
            )
            save(edits = listOf(Edit.RemoveCategory(pets.id, null)))
            assertEquals(
                listOf("Pets"),
                list
                    .choices()
                    .goneCategories
                    .map { it.name },
            )
        }

    @Test
    fun `filters leave changes out and say how many`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop"))
            save(edits = listOf(Edit.Rename(account("Current"), "Main account")))
            val mine = list.list(HistorySettings(mine = true), 50)
            assertEquals("Only what you did. 1 other change is left out", mine.leftOut)
            assertEquals(listOf("You renamed an account"), titles(HistorySettings(mine = true)))
            val none = list.list(HistorySettings(to = "2026-01-01"), 50)
            assertTrue(none.rows.isEmpty())
            assertEquals("2 other changes are left out", none.leftOut)
            assertEquals(
                "December 2026",
                list
                    .choices()
                    .months
                    .single()
                    .second,
            )
        }

    @Test
    fun `the list is read in parts and from a month`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop"))
            save(edits = listOf(Edit.Rename(account("Current"), "Main account")))
            val part = list.list(HistorySettings(), 1)
            assertEquals(1, part.rows.size)
            assertTrue(part.older)
            val month = list.list(HistorySettings(), 50, month = "2026-11")
            assertTrue(month.rows.isEmpty())
            assertEquals(2, list.list(HistorySettings(), 50, month = "2026-11", newer = 50).rows.size)
        }

    @Test
    fun `the page of a change shows the old and the new date and the date of what went`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop"))
            save(decisions = listOf(RequestDecision.CorrectDate(records().single(), EventTime.DateOnly(LocalDate(2026, 4, 30)))))
            val moved = assertNotNull(changes.change(newest()))
            val kind = moved.kinds.single()
            assertEquals("Another date", kind.title)
            assertEquals("2 May 2026 → 30 April 2026", kind.rows.single().note)
            save(sources = mapOf("May.csv" to SourceChange.REMOVE))
            val removed = assertNotNull(changes.change(newest()))
            assertEquals("30 April 2026", removed.gone.single().date)
            assertNull(removed.gone.single().transaction)
        }

    @Test
    fun `what a file added is listed and can be narrowed`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop", "2026-05-03" to "Cafe"))
            val id = newest()
            val page = assertNotNull(changes.change(id))
            assertEquals("May.csv was added", page.title)
            assertEquals("2 new payments.", page.answer)
            assertEquals("Undo", page.undo)
            assertEquals("It is in force", page.verdict.says)
            assertEquals(2, changes.made(id, 50).size)
            assertEquals(listOf("Paid Cafe"), changes.made(id, 50, search = "cafe").map { it.text })
            assertEquals(listOf("Paid Shop"), changes.made(id, 50, account = account("Shop")).map { it.text })
        }

    @Test
    fun `undoing shows what will happen and can be done again`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop"))
            val added = newest()
            val step = changes.previewUndo(added, confirm = {}, dismiss = {})
            val view = assertNotNull(step.view)
            assertEquals("What undoing it will do", view.title)
            assertEquals("1 payment disappears.", view.verdict)
            assertEquals(added, newest(), "Nothing is saved yet")
            val saved = assertNotNull(assertNotNull(step.save).invoke().view)
            assertEquals("What undoing it did", saved.title)
            assertEquals("You undid: May.csv was added", titles().first())
            val undone = assertNotNull(changes.change(added))
            assertNull(undone.undo)
            assertEquals("It has been undone", undone.verdict.says)
            val undo = assertNotNull(changes.change(newest()))
            assertEquals("Do it again", undo.undo)
        }

    @Test
    fun `a download that tidied up an account can still be undone`() =
        history {
            generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
            val download =
                list
                    .list(HistorySettings(), 100)
                    .rows
                    .filterIsInstance<HistoryRow.One>()
                    .first { it.line.title.endsWith("was downloaded") }
            assertEquals("Undo", assertNotNull(changes.change(download.line.change)).undo)
            assertNotNull(changes.previewUndo(download.line.change, confirm = {}, dismiss = {}).view)
        }

    @Test
    fun `what was changed again since is left and named`() =
        history {
            add(file("May.csv", "2026-05-02" to "Shop"))
            save(edits = listOf(Edit.Rename(account("Current"), "Main account")))
            val renamed = newest()
            save(edits = listOf(Edit.Rename(account("Main account"), "Spending")))
            val page = assertNotNull(changes.change(renamed))
            assertEquals("Partly replaced by later changes", page.verdict.says)
            assertTrue(page.links.any { it.says.startsWith("Changed again since: You renamed an account") }, "${page.links}")
            val view = assertNotNull(changes.previewUndo(renamed, confirm = {}, dismiss = {}).view)
            assertTrue(view.sections.any { it.title == "Changed again since, and left as they are" }, "${view.sections}")
        }
}
