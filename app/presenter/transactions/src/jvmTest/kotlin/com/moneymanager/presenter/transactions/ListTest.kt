package com.moneymanager.presenter.transactions

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.Ledger
import com.moneymanager.database.integrityProblems
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.applyRequest
import com.moneymanager.importer.createCategory
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.parts.Saves
import com.moneymanager.query.AttributeFilter
import com.moneymanager.query.CategoryFilter
import com.moneymanager.query.TransactionFilter
import com.moneymanager.query.TransactionQueries
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.PAID_TIME
import com.moneymanager.test.database.PaidFile
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ListTest {
    private class World(
        ledger: Ledger,
        scope: CoroutineScope,
    ) {
        val database = ledger.database
        private var later = PAID_TIME.time.toEpochMilliseconds()
        val pages =
            TransactionPages(
                ledger,
                { Instant.fromEpochMilliseconds(++later).onTestDevice() },
                SaveQueues(scope, TaskManager(scope)),
                TimeZone.UTC,
            )

        suspend fun import(vararg files: PaidFile) = apply(ImportRequest(files.map { it.batch() }, PAID_TIME))

        suspend fun apply(request: ImportRequest) {
            val report = database.applyRequest(request)
            assertEquals(RequestStatus.SAVED, report.status, report.problems.joinToString())
        }

        suspend fun settled(): Saves<Long, List<String>> {
            var state = pages.saves.state.first { !it.busy || it.asking != null }
            while (state.asking != null) {
                pages.saves.answer(true)
                state = pages.saves.state.first { !it.busy }
            }
            assertEquals(emptyMap(), state.refused)
            return state
        }

        suspend fun rows(filter: TransactionFilter = TransactionFilter()) = pages.list.read(filter).rows

        /** Two sources of one account that say another amount of one payment, which a person says are one. */
        suspend fun disagreement() {
            import(
                PaidFile("Everyday", "-650", "Card bill", date = LocalDate(2026, 12, 5), source = "Bank"),
                PaidFile("Everyday", "-640", "Card bill", date = LocalDate(2026, 12, 5), source = "Card"),
                PaidFile("Everyday", "-3", "Bus", date = LocalDate(2026, 12, 7), source = "Later"),
                PaidFile("Everyday", "-4", "Bread", date = LocalDate(2026, 12, 3), source = "Earlier"),
            )
            val records =
                database.read.ledgerQueries
                    .matchedRecords()
                    .awaitAsList()
                    .map { it.record_id }
                    .filter { record ->
                        database.read.queriesQueries
                            .questionRecords(listOf(record))
                            .awaitAsList()
                            .single()
                            .description == "Card bill"
                    }
            apply(ImportRequest(time = PAID_TIME, decisions = listOf(RequestDecision.SameEvent(records[0], records[1], true))))
        }
    }

    private fun world(block: suspend World.() -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                World(ledger, backgroundScope).block()
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    @Test
    fun `what isnt counted is listed at its date and says what differs`() =
        world {
            disagreement()

            val rows = rows()

            // Between the payments of the days around it.
            assertEquals(listOf(false, true, false), rows.map { it.waiting })
            assertEquals("Card bill", rows[1].name)
            val waiting = rows.single { it.waiting }
            assertEquals("Bank.csv says 650 GBP, Card.csv says 640 GBP", waiting.note)
            assertTrue(waiting.amounts.isEmpty())
            assertEquals("2 transactions   Went out 7 GBP   1 not counted yet", pages.list.totals(TransactionFilter()))
        }

    @Test
    fun `the filters keep what isnt counted if they fit it`() =
        world {
            disagreement()

            assertEquals(1, rows(TransactionFilter(notCounted = true)).size)
            assertEquals("1 not counted yet", pages.list.totals(TransactionFilter(notCounted = true)))
            assertEquals(1, rows(TransactionFilter(text = "card bill")).size)
            assertEquals(
                listOf(true),
                rows(TransactionFilter(from = LocalDate(2026, 12, 5), to = LocalDate(2026, 12, 5))).map { it.waiting },
            )
            assertEquals(emptyList(), rows(TransactionFilter(from = LocalDate(2026, 12, 8))))
            assertEquals(emptyList(), rows(TransactionFilter(text = "bus")).filter { it.waiting })
            assertEquals(emptyList(), rows(TransactionFilter(atLeast = BigDecimal("1000"))))
        }

    @Test
    fun `only a window of a long list is kept and it moves both ways`() =
        world {
            generateSampleData(database, SampleSize(1_200), seed = 1, now = PAID_TIME.time)
            val all = pages.list.all(TransactionFilter())
            val filter = TransactionFilter()

            var model = pages.list.read(filter)
            val seen =
                model.rows
                    .filterNot { it.waiting }
                    .map { it.id }
                    .toMutableSet()
            assertNull(model.newer)
            assertEquals(TransactionQueries(database).newest(), seen.first())
            while (model.older != null) {
                model = pages.list.read(filter, assertNotNull(model.older))
                assertTrue(model.rows.count { !it.waiting } <= MOST_KEPT)
                seen += model.rows.filterNot { it.waiting }.map { it.id }
            }
            assertEquals(all, seen)

            val back = mutableSetOf<Long>()
            while (model.newer != null) {
                back += model.rows.filterNot { it.waiting }.map { it.id }
                model = pages.list.read(filter, assertNotNull(model.newer))
                assertTrue(model.rows.count { !it.waiting } <= MOST_KEPT)
            }
            back += model.rows.filterNot { it.waiting }.map { it.id }
            assertEquals(all, back)
        }

    @Test
    fun `the list opens at one payment with those around it`() =
        world {
            generateSampleData(database, SampleSize(1_200), seed = 1, now = PAID_TIME.time)
            val every = TransactionQueries(database).page(limit = 500).rows.map { it.id }
            val middle = every[300]

            val model = pages.list.read(TransactionFilter(), ListWindow(at = middle))

            val ids = model.rows.filterNot { it.waiting }.map { it.id }
            assertEquals(every.subList(250, 350), ids)
            val earlier = pages.list.read(TransactionFilter(), assertNotNull(model.newer))
            assertEquals(every.subList(150, 350), earlier.rows.filterNot { it.waiting }.map { it.id })
            val gone = pages.list.read(TransactionFilter(), ListWindow(at = -5))
            assertEquals(every.first(), gone.rows.first { !it.waiting }.id)
        }

    @Test
    fun `the list opens at a payment that didnt happen`() =
        world {
            generateSampleData(database, SampleSize(1_200), seed = 1, now = PAID_TIME.time)
            val void = rows(TransactionFilter()).first { it.struck }.id

            val model = pages.list.read(TransactionFilter(), ListWindow(at = void))

            assertTrue(model.rows.single { it.id == void && !it.waiting }.struck)
        }

    @Test
    fun `many payments are changed at once and undone together`() =
        world {
            generateSampleData(database, SampleSize(0), seed = 1, now = PAID_TIME.time)
            val chosen = pages.list.all(TransactionFilter())
            val category = pages.choices().categories.first()
            val inIt = TransactionFilter(category = CategoryFilter.Of(category.id))
            val before = pages.list.all(inIt).size

            pages.categoriseAll(chosen, category.id)
            settled()

            assertEquals(chosen.size, pages.list.all(inIt).size)
            pages.saves.undo()
            settled()
            assertEquals(before, pages.list.all(inIt).size)

            pages.detailAll(chosen, "Trip", "Rome")
            settled()
            assertEquals(chosen, pages.list.all(TransactionFilter(attribute = AttributeFilter("Trip", "Rome"))))

            val struck = rows().filter { it.struck }.map { it.id }
            pages.didNotHappenAll(chosen, "Test run")
            settled()
            assertEquals(emptyList(), rows().filterNot { it.waiting || it.struck })
            pages.saves.undo()
            settled()
            assertEquals(struck, rows().filter { it.struck }.map { it.id })
        }

    @Test
    fun `a category is suggested for the chosen from where they went`() =
        world {
            import(
                PaidFile("Everyday card", "-50", "TESCO 1", "Tesco"),
                PaidFile("Everyday card", "-20", "TESCO 2", "Tesco", LocalDate(2026, 11, 1), source = "November"),
            )
            val all = pages.list.all(TransactionFilter())
            assertNull(pages.suggestedFor(all))
            val food = database.createCategory("Food", null, PAID_TIME)
            pages.categorise(all.first(), food)
            settled()
            assertEquals(food, pages.suggestedFor(all))
            pages.categoriseAll(all, food)
            settled()
            assertNull(pages.suggestedFor(all))
        }

    @Test
    fun `where nothing fits the filters the list says how many there are without them`() =
        world {
            import(PaidFile("Everyday card", "-50", "TESCO", "Tesco"))
            assertEquals("Without the filters there is 1", pages.list.unfiltered())
        }
}
