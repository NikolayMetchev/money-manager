package com.moneymanager.presenter.accounts

import com.moneymanager.database.Ledger
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.FormFee
import com.moneymanager.presenter.transactions.OpenForm
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.query.DetailQueries
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.tasks.TaskManager
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

class AccountsPagesTest {
    private fun sample(
        size: Int = 0,
        test: suspend (Ledger, AccountsPages) -> Unit,
    ) = runTest {
        withTestLedger { ledger ->
            val database = ledger.database
            generateSampleData(database, SampleSize(size), seed = 1, now = NOW)
            var later = 0L
            val pages =
                AccountsPages(ledger, { LocalDate(2026, 12, 20) }, {
                    Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice()
                })
            test(ledger, pages)
        }
    }

    private suspend fun AccountsPages.everyItem(): List<AccountItem> {
        val list = list(emptySet())
        return list.groups.flatMap { it.accounts } + list.empty + list.unused + list.others
    }

    private suspend fun AccountsPages.id(name: String): Long = assertNotNull(named(name), "No account $name")

    private suspend fun confirm(outcome: SaveOutcome<Preview>) {
        val asked = assertIs<SaveOutcome.Asks<Preview>>(outcome)
        assertIs<SaveOutcome.Saved<Preview>>(asked.confirm())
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
            withTestLedger { ledger ->
                val pages = AccountsPages(ledger, { LocalDate(2026, 12, 20) }, { NOW.onTestDevice() })
                assertTrue(pages.list(emptySet()).isEmpty)
            }
        }

    @Test
    fun `owners are added one at a time`() =
        sample { _, pages ->
            assertEquals(SaveOutcome.Saved(), pages.add("Pot", null, ""))
            val id = pages.id("Pot")
            assertEquals(SaveOutcome.Saved(), pages.addFact(id, TypedFact.NewOwner("Robin Ash")))
            assertEquals(SaveOutcome.Saved(), pages.addFact(id, TypedFact.NewOwner("Sam Elm")))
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
            val payments = pages.payments(id, PaymentFilter())
            val rows = payments.lines.filterIsInstance<Payment>()
            assertEquals(rows.size, rows.map { it.transaction }.distinct().size)
            assertTrue(rows.all { it.after.isNotEmpty() || page.assets.size > 1 })
            assertNotNull(pages.chart(id, page.assets.first().key))
        }

    @Test
    fun `about says who says each fact and a typed one can be taken away`() =
        sample { _, pages ->
            val id = pages.id("Monzo")
            assertEquals(SaveOutcome.Saved(), pages.addFact(id, TypedFact.AccountId(AccountIdentifier.CardLastFour("9999"))))
            val numbers = assertNotNull(pages.about(id)).sections.single { it.title == "Numbers" }
            val added = numbers.lines.single { "9999" in it.value }
            assertEquals("According to you", added.says)
            assertEquals(SaveOutcome.Saved(), pages.remove(id, assertNotNull(added.removal)))
            val after = assertNotNull(pages.about(id)).sections.single { it.title == "Numbers" }
            assertTrue(after.lines.none { "9999" in it.value })
        }

    @Test
    fun `renaming keeps the old name and a location can be set and cleared`() =
        sample { _, pages ->
            val id = pages.id("Monzo")
            assertEquals(SaveOutcome.Saved(), pages.rename(id, "Daily"))
            val about = assertNotNull(pages.about(id))
            assertEquals("Daily", about.name)
            assertTrue(
                about.sections
                    .single { it.title == "Also called" }
                    .lines
                    .any { it.value == "Monzo" },
            )
            val location = pages.choices().locations.first()
            assertEquals(SaveOutcome.Saved(), pages.set(id, Setting.Location(location.id)))
            val line =
                assertNotNull(pages.about(id))
                    .sections
                    .single { it.title == "Location" }
                    .lines
                    .single()
            assertEquals(SaveOutcome.Saved(), pages.remove(id, assertNotNull(line.removal)))
            assertTrue(assertNotNull(pages.about(id)).sections.none { it.title == "Location" })
        }

    @Test
    fun `an added account is unused until something needs it and deleting all asks first`() =
        sample { _, pages ->
            assertEquals(SaveOutcome.Saved(), pages.add("Spare", null, "Robin Ash"))
            assertEquals(SaveOutcome.Saved(), pages.add("Spare two", null, "Robin Ash"))
            val unused = pages.list(emptySet()).unused.map { it.name }
            assertEquals(listOf("Spare", "Spare two"), unused.sorted())
            val ids = unused.map { pages.id(it) }
            // Not confirming leaves them.
            assertIs<SaveOutcome.Asks<Preview>>(pages.delete(ids))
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
            assertIs<SaveOutcome.Refused>(outcome)
        }

    @Test
    fun `accounts can be marked as different`() =
        sample { _, pages ->
            val first = pages.id("Monzo")
            val second = pages.id("Santander")
            assertEquals(SaveOutcome.Saved(), pages.notSame(first, second))
        }

    @Test
    fun `merging shows what it would do and can be undone`() =
        sample { _, pages ->
            assertEquals(SaveOutcome.Saved(), pages.add("Old pot", null, ""))
            val old = pages.id("Old pot")
            val monzo = pages.id("Monzo")
            val merging = assertNotNull(pages.merging(old, monzo))
            assertEquals("Monzo", merging.survivor.name)
            confirm(pages.merge(merging.survivor, merging.other, "Monzo"))
            assertNull(pages.merging(old, monzo))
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
            val rows = pages.payments(id, PaymentFilter(), PaymentWindow(older = 4)).lines.filterIsInstance<Payment>()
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

    private suspend fun AccountsPages.allPayments(account: Long): List<Payment> =
        payments(account, PaymentFilter(), PaymentWindow(older = 100)).lines.filterIsInstance<Payment>()

    @Test
    fun `payments are found by words and a search has no statement lines`() =
        sample(2000) { _, pages ->
            val id = pages.id("Monzo")
            val every = pages.allPayments(id)
            val word = "Bakery"
            val found = pages.payments(id, PaymentFilter(text = word))
            val rows = found.lines.filterIsInstance<Payment>()
            assertTrue(rows.isNotEmpty())
            assertTrue(rows.size < every.size)
            assertTrue(rows.all { word in it.name })
            assertEquals(found.lines, rows)
        }

    @Test
    fun `the list opens at one payment with those around it and reads on both ways`() =
        sample(2000) { _, pages ->
            val id = pages.id("Monzo")
            val all = pages.allPayments(id)
            val middle = all[all.size / 2].transaction
            val opened = pages.payments(id, PaymentFilter(), PaymentWindow(at = middle))
            val rows = opened.lines.filterIsInstance<Payment>()
            assertTrue(rows.any { it.transaction == middle })
            assertTrue(opened.newer)
            val further = pages.payments(id, PaymentFilter(), PaymentWindow(newer = 1, at = middle))
            assertTrue(further.lines.filterIsInstance<Payment>().size > rows.size)
            val gone = pages.payments(id, PaymentFilter(), PaymentWindow(at = -1))
            assertEquals(
                all.first().transaction,
                gone.lines
                    .filterIsInstance<Payment>()
                    .first()
                    .transaction,
            )
        }

    @Test
    fun `a number that another account has is offered to be moved and takes its payments along`() =
        sample { _, pages ->
            assertEquals(SaveOutcome.Saved(), pages.add("One", null, ""))
            assertEquals(SaveOutcome.Saved(), pages.add("Two", null, ""))
            val one = pages.id("One")
            val two = pages.id("Two")
            val number = TypedFact.AccountId(AccountIdentifier.BankAccount("GB", "000000", "55555555"))
            assertEquals(SaveOutcome.Saved(), pages.addFact(one, number))
            assertEquals(one, assertNotNull(pages.holder(two, number)).id)
            assertNull(pages.holder(one, number))
            assertNull(pages.holder(two, TypedFact.AccountId(AccountIdentifier.CardLastFour("1234"))))
            confirm(pages.move(one, two, number))
            assertEquals(two, assertNotNull(pages.holder(one, number)).id)
        }

    @Test
    fun `a name is moved to another account`() =
        sample { _, pages ->
            assertEquals(SaveOutcome.Saved(), pages.add("One", null, ""))
            assertEquals(SaveOutcome.Saved(), pages.add("Two", null, ""))
            val one = pages.id("One")
            val two = pages.id("Two")
            assertEquals(SaveOutcome.Saved(), pages.addFact(one, TypedFact.Name("Jo Savings")))
            confirm(pages.move(one, two, TypedFact.Name("Jo Savings")))

            suspend fun names(account: Long) =
                assertNotNull(pages.about(account))
                    .sections
                    .filter { it.title == "Also called" }
                    .flatMap { it.lines }
                    .map { it.value }
            assertEquals(listOf("Jo Savings"), names(two))
            assertEquals(emptyList(), names(one))
        }

    @Test
    fun `a pattern shows the names that it fits and says why it can not be used`() =
        sample { _, pages ->
            val id = pages.id("Monzo")
            val fitted = pages.examples(id, "Home.*", through = false)
            assertTrue(fitted.lines.any { it == "Home Store: now Home Store" })
            assertNull(fitted.problem)
            assertTrue(pages.examples(id, "Home", through = false).lines.isEmpty())
            assertNotNull(pages.examples(id, "(", through = false).problem)
            assertEquals(PatternExamples(), pages.examples(id, " ", through = false))
        }

    @Test
    fun `an order says how much was filled and at what price for one`() =
        sample { _, pages ->
            val id = pages.id("Coinvault Exchange")
            val done = pages.orders(id, OrderChoice.DONE, 100).first()
            val filled = assertNotNull(pages.order(done.order)).filled
            assertTrue(filled.first().startsWith("Filled"), filled.toString())
            assertTrue("each on average" in filled.last(), filled.toString())
        }

    @Test
    fun `unexplained money is grouped by what is missing and never set off`() =
        sample { _, pages ->
            val unexplained = pages.unexplained("Unidentified")
            assertEquals(unexplained.payments, unexplained.groups.sumOf { it.payments })
            assertEquals(
                pages
                    .unidentified("Unidentified", PaymentWindow(older = 100))
                    .lines
                    .filterIsInstance<Payment>()
                    .count { !it.struck },
                unexplained.payments,
            )
        }

    @Test
    fun `what was held before the first payment is added by a form and offered to be removed when it no longer fits`() =
        sample { ledger, pages ->
            val database = ledger.database
            val id = pages.id("Marcus")
            val first = LocalDate.parse(pages.allPayments(id).last().date)
            val saving = CoroutineScope(currentCoroutineContext() + Job())
            run {
                var later = 1_000_000L
                val transactions =
                    TransactionPages(
                        ledger,
                        { Instant.fromEpochMilliseconds(NOW.toEpochMilliseconds() + ++later).onTestDevice() },
                        SaveQueues(saving, TaskManager(saving)),
                        TimeZone.UTC,
                    )

                suspend fun type(form: PaymentForm) {
                    transactions.save(OpenForm(null, form), form, LocalDate(2026, 12, 20))
                    var state = transactions.saves.state.first { !it.busy || it.asking != null }
                    while (state.asking != null) {
                        transactions.saves.answer(true)
                        state = transactions.saves.state.first { !it.busy }
                    }
                    assertEquals(emptyMap(), state.refused)
                }

                suspend fun remedies() = assertNotNull(pages.account(id)).verdict.flatMap { it.remedies }
                val gbp =
                    transactions
                        .choices()
                        .assets
                        .first { it.symbol == "GBP" }
                        .id
                val stray =
                    PaymentForm(date = first.minus(DatePeriod(days = 30)).toString(), description = "Stray")
                        .from(FormAccount.Typed("Somebody"))
                        .to(FormAccount.Known(id, "Marcus"))
                        .amount("10")
                        .asset(gbp)
                type(stray)
                val add = remedies().filterIsInstance<Remedy.AddOpening>().single()
                assertEquals("10", add.form.amount)
                // Asked for twice, it is added once: the second report finds that nothing is offered any more.
                val first = pages.reviewOpening(id, add.form.asset)
                val second = pages.reviewOpening(id, add.form.asset)
                assertEquals(1, first.report.transactionsMade.size)
                assertEquals(RequestStatus.SAVED, first.confirm().status)
                assertEquals(RequestStatus.STALE, second.confirm().status)
                assertTrue(
                    pages
                        .reviewOpening(id, add.form.asset)
                        .report.transactionsMade
                        .isEmpty(),
                )
                assertTrue(remedies().none { it is Remedy.AddOpening || it is Remedy.RemoveOpening })
                val typed =
                    pages.allPayments(id).single { it.name == "Somebody" }.transaction
                val key = DetailQueries(database).transaction(typed)?.typed?.firstNotNullOfOrNull { it.content.key }
                confirm(pages.removeTyped(assertNotNull(key)))
                val remove = remedies().filterIsInstance<Remedy.RemoveOpening>().single()
                confirm(pages.removeTyped(remove.source))
                assertTrue(remedies().none { it is Remedy.AddOpening || it is Remedy.RemoveOpening })
            }
            saving.cancel()
        }

    @Test
    fun `each fee of a payment is listed`() =
        sample { ledger, pages ->
            val id = pages.id("Marcus")
            val saving = CoroutineScope(currentCoroutineContext() + Job())
            val transactions = TransactionPages(ledger, { NOW.onTestDevice() }, SaveQueues(saving, TaskManager(saving)), TimeZone.UTC)
            val gbp =
                transactions
                    .choices()
                    .assets
                    .first { it.symbol == "GBP" }
                    .id
            val fee = FormFee(FormAccount.Known(id, "Marcus"), "0.25", gbp)
            val form =
                PaymentForm(date = "2026-12-19", fees = listOf(fee, fee.copy(amount = "0.5")))
                    .from(FormAccount.Known(id, "Marcus"))
                    .to(FormAccount.Typed("Somebody"))
                    .amount("10")
                    .asset(gbp)
            transactions.save(OpenForm(null, form), form, LocalDate(2026, 12, 20))
            var state = transactions.saves.state.first { !it.busy || it.asking != null }
            while (state.asking != null) {
                transactions.saves.answer(true)
                state = transactions.saves.state.first { !it.busy }
            }
            assertEquals(emptyMap(), state.refused)
            val paid = pages.allPayments(id).single { it.name == "Somebody" }
            assertEquals(listOf("0.25", "0.5"), paid.fees.map { it.number.trimStart('£') }.sorted(), paid.fees.toString())
            saving.cancel()
        }

    @Test
    fun `a delete preview becomes stale after another account is saved`() =
        sample { _, pages ->
            assertEquals(SaveOutcome.Saved(), pages.add("Spare", null, ""))
            val spare = pages.id("Spare")
            val preview = assertIs<SaveOutcome.Asks<Preview>>(pages.delete(listOf(spare)))
            assertEquals(SaveOutcome.Saved(), pages.add("New pot", null, ""))
            val refused = assertIs<SaveOutcome.Refused>(preview.confirm())
            assertEquals("The database changed after the preview", refused.reason)
            assertEquals(spare, pages.id("Spare"))
            confirm(pages.delete(listOf(spare)))
            assertNull(pages.named("Spare"))
        }
}
