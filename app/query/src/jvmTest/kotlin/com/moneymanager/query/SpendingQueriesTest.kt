package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.repository.repositories
import com.moneymanager.database.writer.write
import com.moneymanager.domain.model.ImportRecord
import com.moneymanager.domain.model.LineAccount
import com.moneymanager.domain.model.TransactionIdentifier
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importer.MergeOutcome
import com.moneymanager.importer.categorise
import com.moneymanager.importer.createCategory
import com.moneymanager.importer.createEntity
import com.moneymanager.importer.decideRefund
import com.moneymanager.importer.mergeEntity
import com.moneymanager.test.database.onTestDevice
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private val MARCH = LocalDate(2026, 3, 1) to LocalDate(2026, 3, 31)
private val APRIL = LocalDate(2026, 4, 1) to LocalDate(2026, 4, 30)

private fun Pair<LocalDate, LocalDate>.span() = DateSpan(first, second)

class SpendingQueriesTest {
    private val receipt = TransactionIdentifier("Receipt", "R-1")

    private fun purchase(date: String = "2026-03-01") = payment(date, "Shop", "40").copy(identifiers = setOf(receipt))

    private fun refund(
        date: String,
        amount: String,
    ) = record(date, "Refund", own("Current", amount), line("Shop", "-$amount")).copy(refundOf = setOf(receipt))

    /** Category, asset, came in and went out, of each line. */
    private suspend fun LedgerDatabase.spending(period: Pair<LocalDate, LocalDate>): List<String> {
        val names =
            this.repositories.categories
                .nodes()
                .associate { it.id to it.name }
        return SpendingQueries(this)
            .period(period.first, period.second)
            .map { "${it.category?.let(names::get) ?: "none"} ${it.asset.symbol} in ${it.cameIn} out ${it.wentOut}" }
    }

    /** Puts what was paid on 1 March in the category Food. */
    private suspend fun LedgerDatabase.categoriseAsFood() {
        val category = createCategory("Food", null, NOW.onTestDevice())
        val first =
            read.ledgerQueries
                .matchedRecords()
                .awaitAsList()
                .minOf { it.transaction_id }
        categorise(listOf(recordIn(first)), category, NOW.onTestDevice())
    }

    private fun spending(
        vararg records: ImportRecord,
        test: suspend (LedgerDatabase) -> Unit,
    ) = engineLedger { database ->
        database.import(statement("current", records.toList()))
        test(database)
    }

    @Test
    fun `what may be missing for a person says which of our accounts are left out`(): Unit =
        spending(purchase()) { database ->
            val jo = database.createEntity(EntityKind.PERSON, "Jo Bloggs", NOW.onTestDevice())

            val gaps = SpendingQueries(database).gaps(MARCH.span(), setOf(jo))

            assertEquals(1, gaps.noOwner)
            assertEquals(0, gaps.others)
        }

    @Test
    fun `a full refund leaves nothing spent in the category of its purchase`(): Unit =
        spending(purchase(), refund("2026-03-09", "40")) { database ->
            database.categoriseAsFood()
            assertEquals(listOf("Food GBP in 0 out 0"), database.spending(MARCH))
        }

    @Test
    fun `a partial refund takes its part off`(): Unit =
        spending(purchase(), refund("2026-03-09", "15")) { database ->
            database.categoriseAsFood()
            assertEquals(listOf("Food GBP in 0 out 25"), database.spending(MARCH))
        }

    @Test
    fun `transaction totals follow refund decisions even when purchases are filtered out`(): Unit =
        spending(purchase(), payment("2026-03-03", "Shop", "40"), refund("2026-03-09", "15")) { database ->
            val transactions = TransactionQueries(database)
            val filter = TransactionFilter(text = "Refund")
            val refundTransaction = transactions.ids(filter).single()
            val returned = database.recordIn(refundTransaction)
            val [other, original] = (transactions.ids() - refundTransaction).map { database.recordIn(it) }

            suspend fun assertTotals(
                cameIn: String,
                wentOut: String,
            ) {
                val totals = transactions.totals(filter)
                assertEquals(1, totals.count)
                val total = totals.totals.single()
                assertEquals(cameIn, total.cameIn.toString())
                assertEquals(wentOut, total.wentOut.toString())
            }

            assertTotals("0", "-15")
            database.write.matchingEvidenceQueries.saveIdentifier(other, receipt.value, receipt.type)
            assertTotals("15", "0")
            database.decideRefund(returned, other, false, NOW.onTestDevice())
            assertTotals("0", "-15")
            database.decideRefund(returned, original, false, NOW.onTestDevice())
            assertTotals("15", "0")
            database.decideRefund(returned, other, true, NOW.onTestDevice())
            assertTotals("0", "-15")
        }

    @Test
    fun `a refund in another period is taken off that period`(): Unit =
        spending(purchase(), refund("2026-04-09", "15")) { database ->
            database.categoriseAsFood()
            assertEquals(listOf("Food GBP in 0 out 40"), database.spending(MARCH))
            assertEquals(listOf("Food GBP in 0 out -15"), database.spending(APRIL))
        }

    @Test
    fun `what has no category and each asset are apart`(): Unit =
        spending(
            payment("2026-03-01", "Shop", "40"),
            payment("2026-03-02", "Hotel", "90", "USD"),
            record("2026-03-03", "Pay", own("Current", "100"), line("Employer", "-100")),
        ) { database ->
            assertEquals(listOf("none GBP in 100 out 40", "none USD in 0 out 90"), database.spending(MARCH))
        }

    @Test
    fun `several periods are read at once and say what was refunded`() =
        spending(purchase(), refund("2026-04-09", "15")) { database ->
            database.categoriseAsFood()
            val [march, april] = SpendingQueries(database).periods(listOf(MARCH.span(), APRIL.span()))
            assertEquals(listOf("40 0"), march.lines.map { "${it.wentOut} ${it.refunded}" })
            assertEquals(listOf("-15 15"), april.lines.map { "${it.wentOut} ${it.refunded}" })
        }

    @Test
    fun `payments without a category are by who was paid with what the latest earlier one was given`() =
        spending(
            payment("2026-03-01", "Shop", "40"),
            payment("2026-03-02", "Shop", "10"),
            payment("2026-03-03", "Shop", "5"),
            payment("2026-03-04", "Cafe", "3"),
        ) { database ->
            database.categoriseAsFood()
            val groups = SpendingQueries(database).uncategorised(null)
            assertEquals(
                listOf("Cafe 3 none", "Shop 5 10 Food"),
                groups
                    .sortedBy { it.account.name }
                    .map { group ->
                        val amounts = group.payments.joinToString(" ") { it.amount.toString() }
                        "${group.account.name} $amounts ${group.suggestion?.name ?: "none"}"
                    },
            )
            val paid = SpendingQueries(database).paid(CategoryFilter.None, MARCH.span())
            assertEquals(listOf("Shop 2 15", "Cafe 1 3"), paid.map { "${it.account.name} ${it.payments} ${it.wentOut}" })
            assertEquals(LocalDate(2026, 3, 4), SpendingQueries(database).paymentDayNear(LocalDate(2026, 5, 1)))
            assertEquals(LocalDate(2026, 3, 1), SpendingQueries(database).paymentDayNear(LocalDate(2026, 1, 1)))
        }

    private fun called(
        date: String,
        other: String,
        amount: String,
        words: String,
    ) = payment(date, other, amount).copy(attributes = mapOf(BANK_CATEGORY to words))

    @Test
    fun `what a bank calls most of a group is offered where one category has that name`() =
        spending(
            called("2026-03-01", "Shop", "40", "eating_out"),
            called("2026-03-02", "Shop", "10", "eating_out"),
            called("2026-03-03", "Shop", "5", "Transfers"),
            called("2026-03-04", "Cafe", "3", "Shopping"),
            payment("2026-03-05", "Stall", "1"),
        ) { database ->
            database.createCategory("Eating out", null, NOW.onTestDevice())
            val groups = SpendingQueries(database).uncategorised(null).associateBy { it.account.name }
            val shop = assertNotNull(groups.getValue("Shop").bank)
            assertEquals("eating_out", shop.words)
            assertEquals("current", shop.saidBy)
            assertEquals("Eating out", shop.category?.name)
            assertNull(groups.getValue("Shop").suggestion)
            assertNull(assertNotNull(groups.getValue("Cafe").bank).category)
            assertNull(groups.getValue("Stall").bank)
        }

    @Test
    fun `money from an account that was paid before may be a refund`() =
        spending(
            payment("2026-03-01", "Shop", "40"),
            record("2026-03-02", "Back", own("Current", "5"), line("Shop", "-5")),
            record("2026-03-03", "Gift", own("Current", "9"), line("Aunt", "-9")),
        ) { database ->
            val groups = SpendingQueries(database).uncategorised(null).filterNot { it.wentOut }
            val before = groups.associate { it.account.name to it.payments.single().paidBefore }
            assertEquals(mapOf("Shop" to true, "Aunt" to false), before)
        }

    @Test
    fun `of an exchange only the fee was spent`() {
        val fee = line("Current", "1").copy(account = LineAccount.FeeOf(0))
        val exchange =
            record(
                "2026-03-05",
                "Bought ETH",
                own("Current", "-101").copy(exchanged = true),
                own("Current", "0.05", "ETH").copy(exchanged = true),
                fee,
            )
        spending(exchange) { database ->
            assertEquals(listOf("none GBP in 0 out 1"), database.spending(MARCH))
            // Wherever the fee goes, it was spent.
            val current = database.ownAccount("Current")
            val fees = checkNotNull(current.feeAccount)
            assertEquals("Current Fees", fees.name)
            val costs = database.createEntity(EntityKind.ACCOUNT, "Costs", NOW.onTestDevice())
            assertIs<MergeOutcome.Merged>(database.mergeEntity((fees.key as AccountKey.Linked).id, costs, NOW.onTestDevice()))
            assertEquals("Costs", database.ownAccount("Current").feeAccount?.name)
            assertEquals(listOf("none GBP in 0 out 1"), database.spending(MARCH))
        }
    }

    @Test
    fun `accounts merged into one show one fee account`() {
        val fee = line("", "1").copy(account = LineAccount.FeeOf(0))
        engineLedger { database ->
            for ([name, date] in listOf("Current" to "2026-03-05", "Savings" to "2026-04-05")) {
                val bought = record(date, "Bought at $name", own(name, "-11"), line("$name shop", "10"), fee)
                database.import(statement(name, listOf(bought)))
            }
            val [current, savings] = listOf("Current", "Savings").map { (database.ownAccount(it).account.key as AccountKey.Linked).id }
            assertIs<MergeOutcome.Merged>(database.mergeEntity(savings, current, NOW.onTestDevice()))
            assertEquals("Current Fees", database.ownAccount("Current").feeAccount?.name)
            val shown =
                database.repositories.accounts
                    .snapshot()
                    .accounts
                    .map { it.account.name }
            assertEquals(listOf("Current", "Current Fees", "Current shop", "Savings shop"), shown)
        }
    }

    private suspend fun LedgerDatabase.ownAccount(name: String) =
        this.repositories.accounts
            .snapshot()
            .accounts
            .single { it.account.name == name }
}

internal suspend fun LedgerDatabase.recordIn(transaction: Long): Long =
    read.ledgerQueries
        .transactionRecords(transaction)
        .awaitAsList()
        .first()
        .id
