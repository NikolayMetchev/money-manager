package com.moneymanager.test.comparison

import com.moneymanager.csv.CsvParser
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class GiftTest {
    @Test
    fun a_csv_file_is_given_as_text_that_reads_back_the_same() {
        val rows = listOf(listOf("Smith, Jones", "said \"hello\""), listOf("two\nlines", ""))
        val source = ScenarioSource(ScenarioFile.Csv("a.csv", listOf("Name", "Note"), rows), account = "Monzo")

        val given = Scenario("a", listOf(source)).gift().sources.single() as Given.File

        val read = CsvParser().parse(given.content.decodeToString())
        assertEquals(listOf("Name", "Note"), read.headers)
        assertEquals(rows, read.rows)
        assertEquals("Monzo", given.account)
    }

    @Test
    fun the_cards_of_the_accounts_are_given() = assertEquals(mapOf("Crypto.com Card" to "7721"), Corpus.CURVE.gift().cards)

    @Test
    fun a_download_and_a_statement_are_given_as_they_came() {
        val api = Corpus.KRAKEN_API
        assertEquals(
            api.sources.map { (it.file as ScenarioFile.Api).responses },
            api.gift().sources.map { (it as Given.Download).answers },
        )

        val qif = Corpus.AMEX_SANTANDER
        assertContentEquals(
            (qif.sources.first().file as ScenarioFile.Qif).content.encodeToByteArray(),
            (qif.gift().sources.first() as Given.File).content,
        )
    }
}
