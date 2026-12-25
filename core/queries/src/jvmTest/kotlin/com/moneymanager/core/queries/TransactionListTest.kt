package com.moneymanager.core.queries

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.model.ImportRecord
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TransactionListTest {
    private fun ledger(
        vararg records: ImportRecord,
        test: suspend TransactionQueries.() -> Unit,
    ) = engineLedger { database ->
        database.import(statement("current", records.toList()))
        TransactionQueries(database).test()
    }

    private fun spent() =
        arrayOf(
            record("2026-04-01", "TESCO STORES", own("Current", "-25"), line("Tesco", "25")),
            record("2026-04-02", "April", own("Current", "-900"), line("Landlord", "900")),
        )

    private suspend fun TransactionQueries.found(filter: TransactionFilter) = page(filter, 50).rows.map { it.description }

    private suspend fun TransactionQueries.sums() =
        totals().let { totals ->
            totals.count to totals.totals.map { "${it.asset.symbol} out ${it.wentOut} in ${it.cameIn}" }
        }

    @Test
    fun `all that is set in a filter has to fit`() =
        ledger(*spent()) {
            assertEquals(listOf("TESCO STORES"), found(TransactionFilter(text = "tesco st")))
            assertEquals(listOf("April"), found(TransactionFilter(text = "landl")))
            assertEquals(listOf("April"), found(TransactionFilter(atLeast = BigDecimal("900"), atMost = BigDecimal("900"))))
            assertEquals(listOf("TESCO STORES"), found(TransactionFilter(atMost = BigDecimal("100"))))
            assertEquals(emptyList(), found(TransactionFilter(text = "tesco", atLeast = BigDecimal("100"))))
            assertEquals(listOf("April", "TESCO STORES"), found(TransactionFilter(category = CategoryFilter.None)))
        }

    @Test
    fun `an amount that is typed is found whichever way it went`() =
        ledger(*spent()) {
            assertEquals(listOf("April"), found(TransactionFilter(text = "-900.00")))
            assertEquals(listOf("TESCO STORES"), found(TransactionFilter(text = "25")))
            assertEquals(emptyList(), found(TransactionFilter(text = "24.99")))
        }

    @Test
    fun `both ends of a date range are in it and no range keeps every row`() =
        ledger(*spent()) {
            assertEquals(listOf("April", "TESCO STORES"), found(TransactionFilter()))
            assertEquals(listOf("TESCO STORES"), found(TransactionFilter(to = LocalDate(2026, 4, 1))))
            assertEquals(listOf("April"), found(TransactionFilter(from = LocalDate(2026, 4, 2))))
        }

    @Test
    fun `what only moved between our own accounts has no sign and doesn't count`() =
        ledger(
            record("2026-04-01", "To savings", own("Current", "-100"), line("Savings", "100")),
            record("2026-03-01", "Interest", own("Savings", "1"), line("Bank", "-1")),
            record("2026-04-02", "Milk", own("Current", "-30"), line("Shop", "30")),
            record("2026-04-03", "Pay", own("Current", "500"), line("Employer", "-500")),
        ) {
            val moved = page(TransactionFilter(), 10).rows.single { it.description == "To savings" }
            assertEquals(emptyList(), moved.changes)
            assertEquals(4 to listOf("GBP out 30 in 501"), sums())
        }

    @Test
    fun `a narrowed list of an account has no balance`() =
        ledger(*spent()) {
            val current =
                assertNotNull(
                    page(TransactionFilter(), 10)
                        .rows
                        .first()
                        .legs
                        .firstOrNull { it.account.name == "Current" },
                ).account.key
            val row = page(TransactionFilter(current, text = "tesco"), 10).rows.single()
            assertNull(row.legs.first().balanceAfter)
        }

    @Test
    fun `an exchange says what was given for what and is left out of the totals`() =
        ledger(
            record(
                "2026-04-01",
                "Bought EUR",
                own("Current", "-100").copy(exchanged = true),
                own("Current", "115", "EUR").copy(exchanged = true),
            ),
        ) {
            assertEquals(true, page(TransactionFilter(), 10).rows.single().exchange)
            assertEquals(1 to emptyList(), sums())
        }
}
