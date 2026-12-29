package com.moneymanager.presenter.why

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.integrityProblems
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

/** The pages of Why and History over the sample data, which has something of each kind. */
class WhyPagesTest {
    private fun sample(test: suspend (LedgerDatabase, WhyPages) -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(20), seed = 1, now = NOW)
                var later = NOW.toEpochMilliseconds()
                test(database, WhyPages(ledger) { stamp(++later) })
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private fun stamp(millis: Long): ChangeStamp = Instant.fromEpochMilliseconds(millis).onTestDevice()

    private suspend fun LedgerDatabase.transactions(): List<Long> =
        read.ledgerQueries
            .matchedRecords()
            .awaitAsList()
            .map { it.transaction_id }
            .distinct()

    private suspend fun WhyPages.every(database: LedgerDatabase): List<TransactionWhy> =
        database.transactions().map { assertNotNull(transaction(it)) }

    @Test
    fun `every transaction of the sample says why and leads to where each amount says so`() =
        sample { database, pages ->
            val all = pages.every(database)
            assertTrue(all.isNotEmpty())
            var places = 0
            for (why in all) {
                for (amount in why.amounts) {
                    for (record in amount.fact.supports.flatMap { it.records }) {
                        val line = record.line ?: continue
                        val place = assertNotNull(pages.place(amount.leg, line))
                        place.rows.forEach { assertNotNull(pages.row(place.sourceId, it)) }
                        assertTrue(place.rows.isNotEmpty() || place.items.isNotEmpty() || place.typed.isNotEmpty())
                        places++
                    }
                }
                assertTrue(pages.history(why.id).lines.isNotEmpty())
            }
            assertTrue(places > 0)
        }

    @Test
    fun `use this takes the other record and taking it back restores the first`() =
        sample { database, pages ->
            val [id, offered] =
                pages.every(database).firstNotNullOf { why ->
                    why.descriptionFact.supports
                        .firstNotNullOfOrNull { it.useThis }
                        ?.let { why.id to it }
                }
            val before = assertNotNull(pages.transaction(id))

            assertIs<SaveOutcome.Saved<Preview>>(pages.ask(id, offered))

            val chosen = assertNotNull(pages.transaction(id))
            assertTrue(chosen.descriptionFact.rests.endsWith("chosen by you"), chosen.descriptionFact.rests)
            assertNull(
                chosen.descriptionFact.supports
                    .first()
                    .useThis,
            )

            assertIs<SaveOutcome.Saved<Preview>>(pages.ask(id, assertNotNull(chosen.descriptionFact.withdraw)))

            assertEquals(before.descriptionFact.value, assertNotNull(pages.transaction(id)).descriptionFact.value)
        }

    @Test
    fun `not the same payment says what it will do and saves only when confirmed`() =
        sample { database, pages ->
            val [id, apart] =
                pages.every(database).firstNotNullOf { why ->
                    why.amounts
                        .flatMap { it.fact.supports }
                        .firstNotNullOfOrNull { it.notTheSame }
                        ?.let { why.id to it }
                }
            val count = database.transactions().size

            val asked = assertIs<SaveOutcome.Asks<Preview>>(pages.ask(id, apart))

            assertEquals(count, database.transactions().size)
            assertTrue(asked.preview.lines.any { "payment" in it }, asked.preview.lines.toString())
            assertIs<SaveOutcome.Saved<Preview>>(asked.confirm())
            assertTrue(database.transactions().size > count)
        }

    @Test
    fun `a change in the history is undone after a preview`() =
        sample { database, pages ->
            val [id, offered] =
                pages.every(database).firstNotNullOf { why ->
                    why.descriptionFact.supports
                        .firstNotNullOfOrNull { it.useThis }
                        ?.let { why.id to it }
                }
            val before = assertNotNull(pages.transaction(id)).descriptionFact.value
            assertIs<SaveOutcome.Saved<Preview>>(pages.ask(id, offered))
            val latest = pages.history(id).lines.first()
            assertEquals("You changed it", latest.title)
            assertTrue(latest.differences.single().startsWith("Description  "), latest.differences.toString())

            val asked = assertIs<SaveOutcome.Asks<Preview>>(pages.ask(id, assertNotNull(latest.undo)))
            assertIs<SaveOutcome.Saved<Preview>>(asked.confirm())

            assertEquals(before, assertNotNull(pages.transaction(id)).descriptionFact.value)
        }

    @Test
    fun `an exchange of the sample says what was given for what and its price`() =
        sample { database, pages ->
            val exchanges = pages.every(database).filter { it.exchange.isNotEmpty() }
            assertTrue(exchanges.isNotEmpty())
            assertTrue(exchanges.all { it.exchange.startsWith("Gave ") && " for " in it.exchange })
            assertTrue(exchanges.any { it.price.startsWith("1 ") && " was " in it.price }, exchanges.first().price)
        }
}
