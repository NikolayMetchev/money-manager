package com.moneymanager.csvimporter

import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.SourceRow
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.regex.compileRegex
import com.moneymanager.regex.firstMatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GuessTest {
    private fun table(vararg rows: String) = Table(FileKind.CSV, "example.csv", rows.map { it.split(",") })

    @Test
    fun `a bank's table gives a strategy that reads it`() {
        val table =
            table(
                "Date,Type,Name,Amount,Balance,Reference",
                "30/06/2026,PAYMENT,Corner Shop,-8.40,2140.18,CARD 1",
                "29/06/2026,FEE,Example Bank,-5.00,2148.58,CARD 2",
                "26/06/2026,PAYMENT,Acme Ltd,2480.00,2153.58,SALARY",
            )

        val guess = guessStrategy(table, "Example", "GBP")

        assertEquals(listOf("Date"), guess.took[GuessedPart.DATE])
        assertEquals(listOf("Amount"), guess.took[GuessedPart.AMOUNT])
        assertEquals(listOf("Balance"), guess.took[GuessedPart.BALANCE])
        assertEquals(listOf("Name"), guess.took[GuessedPart.NAME])
        assertEquals(listOf("Reference"), guess.took[GuessedPart.DESCRIPTION])
        assertEquals(emptyList(), guess.otherDateFormats)
        assertEquals(emptyList(), guess.strategy.problems())
        assertTrue(guess.strategy.fits(table))
        val output = guess.strategy.read(guess.strategy.tableRows(table, 0), AccountRecord(listOf(Fact("Mine")), emptyList()))
        assertEquals(3, output.records.size)
        assertEquals(emptyList(), output.unread)
        assertEquals(
            3,
            output.records
                .first()
                .lines.size,
        )
    }

    @Test
    fun `money out and in are added up and a day that could be a month is said`() {
        val table =
            table(
                "Completed,Details,Paid out,Paid in,Currency",
                "01/06/2026,Shop,8.40,,EUR",
                "02/06/2026,Employer,,100.00,EUR",
            )

        val guess = guessStrategy(table, "Other", null)

        assertEquals(listOf("MM/dd/yyyy"), guess.otherDateFormats)
        assertEquals(listOf("Currency"), guess.took[GuessedPart.CURRENCY])
        val output = guess.strategy.read(guess.strategy.tableRows(table, 0), AccountRecord(listOf(Fact("Mine")), emptyList()))
        assertEquals(
            listOf("-8.4", "8.4"),
            output.records
                .first()
                .amounts()
                .map { it.second },
        )
        assertEquals(
            SourceRow(0, 1),
            output.records
                .first()
                .lines
                .first()
                .rows
                .single(),
        )
    }

    @Test
    fun `what cannot be guessed is left open`() {
        val guess = guessStrategy(table("Word,Other", "a,b"), "Odd", null)

        assertEquals(setOf(GuessedPart.DATE, GuessedPart.AMOUNT, GuessedPart.NAME, GuessedPart.CURRENCY), guess.open)
    }

    @Test
    fun `a pattern is written from the parts of a line`() {
        val line = "02 Jun    CORNER SHOP           8.40"
        val pattern =
            patternFrom(
                line,
                listOf(Marked("day", 0..5), Marked("payee", 10..20), Marked("amount", 32..35)),
            )
        val regex = compileRegex(pattern)

        val other = checkNotNull(regex.firstMatch("14 May  BOOKS & THINGS (LONDON)  1,380.15"))

        assertEquals("14 May", other.groups["day"]?.value)
        assertEquals("BOOKS & THINGS (LONDON)", other.groups["payee"]?.value)
        assertEquals("1,380.15", other.groups["amount"]?.value)
        assertTrue(!regex.containsMatchIn("Date      Description         Amount"))
    }
}
