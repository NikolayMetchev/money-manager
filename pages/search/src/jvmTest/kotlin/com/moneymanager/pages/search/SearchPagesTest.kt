package com.moneymanager.pages.search

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.accounts.AccountsPages
import com.moneymanager.test.core.db.onTestDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

class SearchPagesTest {
    private fun search(test: suspend (SearchPages) -> Unit) =
        runTest {
            withInMemoryLedger { database: MoneyManagerDatabase ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                val accounts = AccountsPages(database, { LocalDate(2026, 12, 20) }, { NOW.onTestDevice() })
                test(SearchPages(database, accounts, Dispatchers.Unconfined))
            }
        }

    @Test
    fun `an account is found by a name it was once called and says so`() =
        search { pages ->
            val found = pages.index().find("monzo current")

            val account = found.accounts.single()
            assertEquals("Monzo", account.name)
            assertTrue("Also called Monzo current account" in account.about, account.about)
        }

    @Test
    fun `an account is found by a number with or without its spaces`() =
        search { pages ->
            val index = pages.index()

            assertTrue(index.find("60-16-13").accounts.any { it.name == "Santander" })
            assertTrue(index.find("12345678").accounts.any { it.name == "Monzo" })
            assertTrue(
                "4321" in
                    index
                        .find("4321")
                        .accounts
                        .first { it.name == "Monzo" }
                        .about,
            )
        }

    @Test
    fun `people and files are found by their names`() =
        search { pages ->
            val index = pages.index()

            assertEquals(listOf("Jo Rivers", "Sam Rivers"), index.find("rivers").people.map { it.name })
            assertTrue(index.find("koinly-export").files.any { it.name == "koinly-export.csv" })
            assertEquals(Found(), index.find("   "))
        }

    @Test
    fun `payments are found by their words and by an amount`() =
        search { pages ->
            val words = pages.payments("Kettle")
            val amount = pages.payments("-3,000")

            assertEquals(2, words.list.rows.size, words.list.rows.joinToString { it.name })
            assertNull(words.all)
            assertEquals("", words.said)
            assertTrue(amount.list.rows.isNotEmpty())
            assertTrue(
                amount.list.rows.any { row -> row.name == "Santander → Coinvault Exchange" },
                amount.list.rows.joinToString { it.name },
            )
            assertEquals("Also those of 3,000", amount.said)
        }

    @Test
    fun `more payments than are shown leads to the list of them`() =
        search { pages ->
            val found = pages.payments("o")

            assertEquals(PAYMENTS_SHOWN, found.list.rows.size)
            assertEquals("o", assertNotNull(found.all).filter.text)
        }
}
