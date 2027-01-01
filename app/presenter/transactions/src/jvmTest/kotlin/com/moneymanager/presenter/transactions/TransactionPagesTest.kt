package com.moneymanager.presenter.transactions

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.Ledger
import com.moneymanager.database.integrityProblems
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.presenter.parts.SaveQueues
import com.moneymanager.presenter.parts.Saves
import com.moneymanager.query.DetailQueries
import com.moneymanager.query.Total
import com.moneymanager.query.TransactionDetail
import com.moneymanager.query.TransactionFilter
import com.moneymanager.query.TransactionTotals
import com.moneymanager.query.WhyQueries
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.tasks.TaskManager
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

private val NOW = Instant.parse("2026-12-20T00:00:00Z")
private val TODAY = LocalDate(2026, 12, 20)

class TransactionPagesTest {
    private class World(
        ledger: Ledger,
        scope: CoroutineScope,
    ) {
        val database = ledger.database
        private var later = NOW.toEpochMilliseconds()
        val pages =
            TransactionPages(
                ledger,
                { Instant.fromEpochMilliseconds(++later).onTestDevice() },
                SaveQueues(scope, TaskManager(scope)),
                TimeZone.UTC,
            )
        val details = DetailQueries(database)

        /** Waits for every save, answers yes to a question and says why one was refused. */
        suspend fun settled(): Saves<Long, List<String>> {
            var state = pages.saves.state.first { !it.busy || it.asking != null }
            while (state.asking != null) {
                pages.saves.answer(true)
                state = pages.saves.state.first { !it.busy }
            }
            assertEquals(emptyMap(), state.refused)
            return state
        }

        suspend fun all(): List<Long> =
            database.read.ledgerQueries
                .matchedRecords()
                .awaitAsList()
                .map { it.transaction_id }
                .distinct()

        /** Adds a payment from the Wallet to the Corner Shop, which are made with it. */
        suspend fun add(
            amount: String = "4.50",
            description: String = "Bread",
            from: FormAccount = FormAccount.Typed("Wallet"),
            to: FormAccount = FormAccount.Typed("Corner Shop"),
        ): Long {
            val before = all().toSet()
            val open = assertNotNull(pages.openForm(null, TODAY))
            val asset =
                pages
                    .choices()
                    .assets
                    .first { it.symbol == "GBP" }
                    .id
            val form =
                open.form
                    .copy(date = "2026-12-01", description = description)
                    .from(from)
                    .to(to)
                    .amount(amount)
                    .asset(asset)
            assertTrue(pages.problems(open, form, TODAY).none)
            pages.save(open, form, TODAY)
            settled()
            return (all() - before).single()
        }

        suspend fun edit(
            id: Long,
            change: suspend (PaymentForm) -> PaymentForm,
        ): TransactionDetail {
            val open = assertNotNull(pages.openForm(id, TODAY))
            val form = change(open.form)
            assertTrue(pages.problems(open, form, TODAY).none, pages.problems(open, form, TODAY).toString())
            pages.save(open, form, TODAY)
            settled()
            return assertNotNull(details.transaction(id))
        }
    }

    private fun sample(test: suspend World.() -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(20), seed = 1, now = NOW)
                World(ledger, backgroundScope).test()
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private fun TransactionDetail.ends() =
        legs.sortedBy { it.leg.amount }.map { "${it.leg.account.name} ${it.leg.amount} ${it.leg.asset.symbol}" }

    @Test
    fun `a payment is added with accounts that are typed and can be undone`() =
        sample {
            val id = add()
            val added = assertNotNull(details.transaction(id))
            assertEquals("Bread", added.description)
            assertEquals(listOf("Wallet -4.5 GBP", "Corner Shop 4.5 GBP"), added.ends())

            pages.saves.undo()
            settled()
            assertNull(details.transaction(id))
        }

    @Test
    fun `changing what only a person typed types it again`() =
        sample {
            val id = add()
            val changed =
                edit(id) { it.copy(description = "Cake", date = "2026-12-02", time = "09:30").amount("6") }
            assertEquals("Cake", changed.description)
            assertEquals("2026-12-02", changed.date)
            assertEquals(listOf("Wallet -6 GBP", "Corner Shop 6 GBP"), changed.ends())
            assertEquals(1, changed.records.size)
            assertEquals("09:30", assertNotNull(pages.openForm(id, TODAY)).form.time)
        }

    @Test
    fun `changing what a file says is remembered over it`() =
        sample {
            val id =
                all().first { id ->
                    val open = assertNotNull(pages.openForm(id, TODAY))
                    val detail = assertNotNull(details.transaction(id))
                    !open.form.more && detail.typed.isEmpty() && detail.voidReason == null
                }
            val before = assertNotNull(details.transaction(id))
            val changed =
                edit(id) { it.copy(description = "Changed").amount("123.45").to(FormAccount.Typed("Somebody")) }
            assertEquals("Changed", changed.description)
            assertEquals(
                listOf("-123.45", "123.45"),
                changed.legs
                    .map { it.leg.amount.toString() }
                    .sorted(),
            )
            assertTrue(changed.ends().any { it.startsWith("Somebody 123.45") })
            assertEquals(before.records.map { it.id }, changed.records.map { it.id })
        }

    @Test
    fun `details and a category are saved and taken away`() =
        sample {
            val id = add()
            val category =
                pages
                    .choices()
                    .categories
                    .first()
                    .id
            val noted = edit(id) { it.copy(category = category, details = listOf(FormDetail("Till", "3"))) }
            assertEquals(category, noted.category?.id)
            assertEquals(listOf("Till" to "3"), noted.attributes.map { it.type to it.value })

            val cleared = edit(id) { it.copy(category = null, details = emptyList()) }
            assertNull(cleared.category)
            assertEquals(emptyList(), cleared.attributes)
        }

    @Test
    fun `a description and a new detail saved together are one change`() =
        sample {
            val id = add()
            val before = WhyQueries(database).history(id).size
            val changed = edit(id) { it.copy(description = "Cake", details = listOf(FormDetail("Till", "3"))) }
            assertEquals("Cake", changed.description)
            assertEquals(listOf("Till"), changed.attributes.map { it.type })
            assertEquals(before + 1, WhyQueries(database).history(id).size)
        }

    @Test
    fun `one that didn't happen is kept and can have happened after all`() =
        sample {
            val id = add()
            pages.didNotHappen(id, "Cancelled")
            settled()
            assertEquals("Cancelled", details.transaction(id)?.voidReason)
            assertEquals(true, pages.actions(id)?.voided)

            pages.happened(id)
            settled()
            assertNull(details.transaction(id)?.voidReason)
        }

    @Test
    fun `money that came back is matched to its purchase and unmatched again`() =
        sample {
            // An account of our own, which money can come back to.
            val own =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .first { it.own }
                    .account
            val mine = FormAccount.Known((own.key as AccountKey.Linked).id, own.name)
            val shop = FormAccount.Typed("Kettle Shop")
            val purchase = add("30", "Kettle", mine, shop)
            val refund = add("30", "Kettle returned", shop, mine)
            val likely = pages.purchases(refund)
            assertEquals(purchase, likely.first().row.id)

            pages.refund(refund, purchase)
            settled()
            assertEquals(purchase, pages.actions(refund)?.refundOf?.id)

            pages.refund(refund, purchase, refunds = false)
            settled()
            assertNull(pages.actions(refund)?.refundOf)
        }

    @Test
    fun `more refunded than spent is said with a minus`() {
        val totals = TransactionTotals(2, listOf(Total(AssetName(AssetKey.Named("GBP"), "GBP"), BigDecimal.ZERO, BigDecimal("-2"))))
        assertEquals("2 transactions   Went out −2 GBP", totalsSentence(totals))
    }

    @Test
    fun `the list is read on and totals are of all that fits`() =
        sample {
            add("1", "Gum")
            val filter = TransactionFilter(text = "gum")
            val model = pages.list.read(filter)
            assertEquals(listOf("Wallet → Corner Shop"), model.rows.map { it.name })
            assertNull(model.older)
            assertEquals("1 transaction", pages.list.totals(filter).substringBefore("   "))
            assertEquals(
                all().size,
                pages.list
                    .read(TransactionFilter())
                    .rows.size,
            )
        }
}
