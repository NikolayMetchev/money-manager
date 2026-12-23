package com.moneymanager.pages.accounts

import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.db.withInMemoryLedger
import com.moneymanager.core.engine.Setting
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.sampledata.SampleSize
import com.moneymanager.core.sampledata.generateSampleData
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.test.core.db.onTestDevice
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

class AccountsPagesTest {
    private fun sample(test: suspend (MoneyManagerDatabase, AccountsPages) -> Unit) =
        runTest {
            withInMemoryLedger { database ->
                generateSampleData(database, SampleSize(0), seed = 1, now = NOW)
                var later = 0L
                val pages =
                    AccountsPages(database, { LocalDate(2026, 12, 20) }) {
                        Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                    }
                test(database, pages)
            }
        }

    private suspend fun AccountsPages.everyItem(): List<AccountItem> {
        val list = list(emptySet())
        return list.groups.flatMap { it.accounts } + list.empty + list.unused + list.others
    }

    private suspend fun AccountsPages.id(name: String): Long = assertNotNull(named(name), "No account $name")

    private suspend fun confirm(outcome: Outcome) {
        val asked = assertIs<Outcome.Ask>(outcome)
        assertNull(asked.preview.confirm())
    }

    @Test
    fun `the list groups what is ours by owners and finds the others by name whatever the case`() =
        sample { _, pages ->
            val list = pages.list(emptySet())
            assertTrue(list.groups.isNotEmpty())
            assertTrue(list.together.isNotEmpty())
            assertTrue(list.others.isNotEmpty())
            val monzo = list.groups.flatMap { it.accounts }.single { it.name == "Monzo" }
            assertTrue(monzo.matches("MONZO"))
            assertTrue(monzo.matches("12345678"))
            assertTrue(!monzo.matches("nothing like it"))
        }

    @Test
    fun `a database with no accounts lists none`() =
        runTest {
            withInMemoryLedger { database ->
                val pages = AccountsPages(database, { LocalDate(2026, 12, 20) }) { NOW.onTestDevice() }
                assertTrue(pages.list(emptySet()).isEmpty)
            }
        }

    @Test
    fun `owners are added one at a time`() =
        sample { _, pages ->
            assertEquals(Outcome.Saved, pages.add("Pot", null, ""))
            val id = pages.id("Pot")
            assertEquals(Outcome.Saved, pages.addFact(id, TypedFact.NewOwner("Robin Ash")))
            assertEquals(Outcome.Saved, pages.addFact(id, TypedFact.NewOwner("Sam Elm")))
            val owners = assertNotNull(pages.about(id)).sections.single { it.title == "Owner" }.lines
            assertEquals(listOf("Robin Ash", "Sam Elm"), owners.map { it.value }.sorted())
        }

    @Test
    fun `choosing one asset of the total leaves the accounts that hold it with that balance alone`() =
        sample { _, pages ->
            val list = pages.list(emptySet())
            val asset = list.together.first().asset
            val only = list.holding(asset).groups.flatMap { it.accounts }
            assertTrue(only.isNotEmpty())
            only.forEach { assertEquals(listOf(it.balances.getValue(asset)), it.amounts) }
        }

    @Test
    fun `a filter by person leaves out the other accounts and counts them`() =
        sample { _, pages ->
            val person = pages.choices().people.first()
            val list = pages.list(setOf(person.id))
            assertTrue(list.ownerless + list.othersOwned > 0)
        }

    @Test
    fun `an account of ours has its payments with the balance after each and its chart`() =
        sample { _, pages ->
            val id = pages.id("Monzo")
            val page = assertNotNull(pages.account(id))
            assertTrue(page.ours)
            assertTrue(page.balances.isNotEmpty())
            val payments = pages.payments(id, PaymentFilter(), 20)
            val rows = payments.lines.filterIsInstance<Payment>()
            assertEquals(20, rows.size)
            assertTrue(rows.all { it.after.isNotEmpty() || page.assets.size > 1 })
            assertTrue(payments.more)
            assertNotNull(pages.chart(id, page.assets.first().key))
        }

    @Test
    fun `about says who says each fact and a typed one can be taken away`() =
        sample { _, pages ->
            val id = pages.id("Monzo")
            assertEquals(Outcome.Saved, pages.addFact(id, TypedFact.AccountId(AccountIdentifier.CardLastFour("9999"))))
            val numbers = assertNotNull(pages.about(id)).sections.single { it.title == "Numbers" }
            val added = numbers.lines.single { "9999" in it.value }
            assertEquals("According to you", added.says)
            assertEquals(Outcome.Saved, pages.remove(id, assertNotNull(added.removal)))
            val after = assertNotNull(pages.about(id)).sections.single { it.title == "Numbers" }
            assertTrue(after.lines.none { "9999" in it.value })
        }

    @Test
    fun `renaming keeps the old name and a location can be set and cleared`() =
        sample { _, pages ->
            val id = pages.id("Monzo")
            assertEquals(Outcome.Saved, pages.rename(id, "Daily"))
            val about = assertNotNull(pages.about(id))
            assertEquals("Daily", about.name)
            assertTrue(
                about.sections
                    .single { it.title == "Also called" }
                    .lines
                    .any { it.value == "Monzo" },
            )
            val location = pages.choices().locations.first()
            assertEquals(Outcome.Saved, pages.set(id, Setting.Location(location.id)))
            val line =
                assertNotNull(pages.about(id))
                    .sections
                    .single { it.title == "Location" }
                    .lines
                    .single()
            assertEquals(Outcome.Saved, pages.remove(id, assertNotNull(line.removal)))
            assertTrue(assertNotNull(pages.about(id)).sections.none { it.title == "Location" })
        }

    @Test
    fun `an added account is unused until something needs it and deleting all asks first`() =
        sample { _, pages ->
            assertEquals(Outcome.Saved, pages.add("Spare", null, "Robin Ash"))
            assertEquals(Outcome.Saved, pages.add("Spare two", null, "Robin Ash"))
            val unused = pages.list(emptySet()).unused.map { it.name }
            assertEquals(listOf("Spare", "Spare two"), unused.sorted())
            val ids = unused.map { pages.id(it) }
            // Not confirming leaves them.
            assertIs<Outcome.Ask>(pages.delete(ids))
            assertEquals(2, pages.list(emptySet()).unused.size)
            confirm(pages.delete(ids))
            assertTrue(pages.list(emptySet()).unused.isEmpty())
        }

    @Test
    fun `an account that records name can be merged and not deleted`() =
        sample { _, pages ->
            val shop = pages.everyItem().first { it.name == "Home Store" }
            val id = (shop.ref as AccountRef).account
            assertTrue(!assertNotNull(pages.account(id)).deletable)
        }

    @Test
    fun `accounts that paid each other are not merged`() =
        sample { _, pages ->
            val monzo = pages.id("Monzo")
            val other = pages.others(monzo).first { it.name == "Santander" }
            val merging = assertNotNull(pages.merging(monzo, other.id))
            val outcome = pages.merge(merging.survivor, merging.other, merging.survivor.name)
            assertIs<Outcome.Refused>(outcome)
        }

    @Test
    fun `merging shows what it would do and can be undone`() =
        sample { _, pages ->
            assertEquals(Outcome.Saved, pages.add("Old pot", null, ""))
            val old = pages.id("Old pot")
            val monzo = pages.id("Monzo")
            val merging = assertNotNull(pages.merging(old, monzo))
            assertEquals("Monzo", merging.survivor.name)
            confirm(pages.merge(merging.survivor, merging.other, "Monzo"))
            val merged = assertNotNull(pages.about(monzo)).sections.single { it.title == "Merged into it" }.lines
            val line = merged.single { it.value == "Old pot" }
            confirm(pages.remove(monzo, assertNotNull(line.removal)))
            val after = assertNotNull(pages.about(monzo)).sections
            assertTrue(after.none { section -> section.title == "Merged into it" && section.lines.any { it.value == "Old pot" } })
        }

    @Test
    fun `an exchange lists its orders with the trades that filled them`() =
        sample { _, pages ->
            val id = pages.id("Coinvault Exchange")
            assertTrue(assertNotNull(pages.account(id)).orders > 0)
            val all = pages.orders(id, OrderChoice.ALL, 100)
            val open = pages.orders(id, OrderChoice.OPEN, 100)
            assertTrue(open.isNotEmpty())
            assertTrue(all.size > open.size)
            val done = pages.orders(id, OrderChoice.DONE, 100).first()
            val order = assertNotNull(pages.order(done.order))
            assertTrue(order.trades.isNotEmpty())
            assertTrue(order.history.isNotEmpty())
            assertNull(pages.order(-1))
        }

    @Test
    fun `a trade inside one account is one line`() =
        sample { _, pages ->
            val id = pages.id("Coinvault Exchange")
            val rows = pages.payments(id, PaymentFilter(), 500).lines.filterIsInstance<Payment>()
            assertTrue(rows.any { it.amounts.size > 1 })
            assertEquals(rows.size, rows.map { it.transaction }.distinct().size)
        }

    @Test
    fun `a shop says what was paid there by year`() =
        sample { _, pages ->
            val shop = pages.everyItem().first { it.name == "Home Store" }
            val page = assertNotNull(pages.account((shop.ref as AccountRef).account))
            assertTrue(!page.ours)
            val paid = page.paid.first()
            assertEquals("Paid there", paid.title)
            assertTrue(paid.years.isNotEmpty())
            assertTrue(paid.years.all { it.months.isNotEmpty() })
        }
}
