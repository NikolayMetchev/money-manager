package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.Standing
import com.moneymanager.observationmatcher.Line
import com.moneymanager.observationmatcher.Movement
import com.moneymanager.observationmatcher.Neighbours
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.match
import com.moneymanager.observationmatcher.recordsFitWindow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NeighboursTest {
    @Test
    fun `every record the window accepts is a neighbour in both directions`() {
        val random = Random(SEED)
        repeat(RUNS) {
            val records =
                List(RECORDS) { id ->
                    val holidays = List(random.nextInt(3)) { START.plus(random.nextInt(DAYS), DateTimeUnit.DAY) }.toSet()
                    record("source$id", id.toLong(), "Card", "-1", START.plus(random.nextInt(DAYS), DateTimeUnit.DAY), holidays)
                }
            val neighbours = Neighbours(records) { setOf(KEY) }
            for (record in records) {
                val found = neighbours.of(record, setOf(KEY)).toSet()
                for ([other, candidate] in records.withIndex()) {
                    if (recordsFitWindow(record, candidate)) assertTrue(other in found, "${record.date} misses ${candidate.date}")
                }
            }
        }
    }

    @Test
    fun `parts on a weekday add up to a payment dated the weekend after`() {
        // Saturday's payment is three business days after Tuesday's parts: Wednesday, Thursday and Friday.
        val trip = record("card", 1, "Card", "-40", TUESDAY, claim = "Uber" to "40")
        val topUp = record("card", 2, "Card", "-60", TUESDAY, claim = "Uber" to "60")
        val uber = record("uber", 3, "Uber", "100", SATURDAY, claim = UNIDENTIFIED to "-100")
        for (input in listOf(listOf(trip, topUp, uber), listOf(uber, topUp, trip))) {
            assertEquals(setOf(setOf(1L, 2L, 3L)), match(input).map { group -> group.map { it.id }.toSet() }.toSet())
        }
    }

    private fun record(
        source: String,
        id: Long,
        own: String,
        amount: String,
        date: LocalDate,
        holidays: Set<LocalDate> = emptySet(),
        claim: Pair<String, String> = "Shop" to "1",
    ): Record =
        Record(
            SourceKey(source),
            date.toString(),
            "Payment",
            listOf(
                Line(Standing.Own, Movement(own, "GBP", BigDecimal(amount))),
                Line(Standing.Claimed, Movement(claim.first, "GBP", BigDecimal(claim.second))),
            ),
            id = id,
            holidays = holidays,
        )

    private companion object {
        const val SEED = 7
        const val RUNS = 200
        const val RECORDS = 12
        const val DAYS = 30
        const val KEY = "key"
        val START = LocalDate(2026, 4, 1)
        val TUESDAY = LocalDate(2026, 4, 7)
        val SATURDAY = LocalDate(2026, 4, 11)
    }
}
