package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.di.repositories
import com.moneymanager.database.feeAccountsInForce
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.domain.model.accounts.accountKey
import com.moneymanager.domain.model.accounts.assetKey
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** The account that amounts name when nobody has said where the money went. */
const val UNIDENTIFIED_ACCOUNT = "Unidentified"

/** An account that has been silent for longer than this before a period isn't said to be missing from it. */
private val LONG_UNUSED = DatePeriod(months = 3)

/** An account whose last payment is this close to the end isn't said to be behind. */
private val NOT_BEHIND = DatePeriod(days = 7)

data class CategoryNode(
    val id: Long,
    val name: String,
    val parent: Long?,
)

/** [category] and all that is part of it. */
fun List<CategoryNode>.withAllIn(category: Long): Set<Long> {
    val children = groupBy { it.parent }
    return generateSequence(listOf(category)) { level ->
        level.flatMap { children[it].orEmpty() }.map { it.id }.ifEmpty { null }
    }.flatten().toSet()
}

/**
 * The Spending place: what did the money go on? Moving money between our own accounts isn't spending it, so what counts is
 * how much each transaction changed what we hold. A transaction that changes our holdings both ways is an exchange, of which
 * only the fees were spent. A refund is taken off what went out, in the category of its purchase.
 */
class SpendingQueries(
    private val database: LedgerDatabase,
) {
    suspend fun categories(): List<CategoryNode> =
        database.read.queriesQueries.categoryTree().awaitAsList().map {
            CategoryNode(it.id, it.name, it.parent_id.takeIf { parent -> parent != 0L })
        }

    /** The totals of the days from [from] to [to], both included, with pay among them. */
    suspend fun period(
        from: LocalDate,
        to: LocalDate,
    ): List<SpendingLine> =
        database.transactionWithResult {
            val read = read(DateSpan(from, to), emptySet())
            totals(read, read.payments, emptyMap()).first
        }

    /**
     * The totals of several periods, read in one pass. With [people], our own accounts are theirs. A payslip without a
     * category is under its job rather than in the lines.
     */
    suspend fun periods(
        spans: List<DateSpan>,
        people: Set<Long> = emptySet(),
    ): List<SpendingPeriod> {
        if (spans.isEmpty()) return emptyList()
        return database.transactionWithResult {
            val read = read(DateSpan(spans.minOf { it.from }, spans.maxOf { it.to }), people)
            val payslips = database.loadPay().payslips.associateBy { it.transaction }
            spans.map { span ->
                val [lines, pay] = totals(read, read.payments.filter { it.date in span }, payslips)
                SpendingPeriod(span, lines, pay)
            }
        }
    }

    /** Each account on the other side of the payments of a category and all in it, or of those without one. */
    suspend fun paid(
        category: CategoryFilter,
        span: DateSpan,
        people: Set<Long> = emptySet(),
    ): List<SpendingPaid> =
        database.transactionWithResult {
            val wanted = (category as? CategoryFilter.Of)?.let { categories().withAllIn(it.category) }
            val read = read(span, people)
            val payslips =
                if (wanted == null) {
                    database
                        .loadPay()
                        .payslips
                        .map { it.transaction }
                        .toSet()
                } else {
                    emptySet()
                }
            val names = accountNames()
            val sums = mutableMapOf<Pair<AccountKey, AssetKey>, Sum>()
            val fitting =
                read.payments.filter {
                    (if (wanted == null) it.category == null else it.category in wanted) && it.transaction !in payslips
                }
            for (payment in fitting) {
                for ([asset, change] in payment.moved.filterValues { it.compareTo(BigDecimal.ZERO) != 0 }) {
                    val sum = sums.getOrPut(payment.other(asset, change) to asset) { Sum() }
                    sum.payments++
                    sum.add(change, payment.refund)
                }
            }
            sums
                .map { [key, sum] ->
                    SpendingPaid(
                        names.of(key.first),
                        read.asset(key.second),
                        sum.payments,
                        sum.cameIn,
                        sum.wentOut,
                        sum.refunded,
                    )
                }.sortedWith(compareByDescending<SpendingPaid> { it.wentOut + it.cameIn }.thenBy { it.account.name.lowercase() })
        }

    /**
     * The payments that have no category, by who was on the other side. Linked refunds and payslips aren't among them.
     * With no [span] they are of all time.
     */
    suspend fun uncategorised(
        span: DateSpan?,
        people: Set<Long> = emptySet(),
    ): List<UnexplainedGroup> =
        database.transactionWithResult {
            // Everything is read, as a suggestion is what an earlier payment was given, of whatever time.
            val read = read(DateSpan(LocalDate(1, 1, 1), LocalDate(9999, 12, 31)), people)
            val payslips =
                database
                    .loadPay()
                    .payslips
                    .map { it.transaction }
                    .toSet()
            val suggestions = mutableMapOf<AccountKey, Long>()
            val paid = mutableSetOf<AccountKey>()
            val found = mutableMapOf<Pair<AccountKey, Boolean>, MutableList<Found>>()
            // Oldest first, so that the latest category stays.
            for (payment in read.payments) {
                for ([asset, change] in payment.moved) {
                    if (change.compareTo(BigDecimal.ZERO) == 0) continue
                    val other = payment.other(asset, change)
                    val category = payment.category
                    if (change < BigDecimal.ZERO) paid += other
                    if (category != null) {
                        suggestions[other] = category
                    } else if (payment.isUnexplained(span, payslips)) {
                        val out = change < BigDecimal.ZERO
                        found.getOrPut(other to out) { mutableListOf() } += Found(payment, asset, change.abs(), !out && other in paid)
                    }
                }
            }
            val ids =
                found.values
                    .flatten()
                    .map { it.payment.transaction }
                    .distinct()
                    .chunked(IN_LIMIT)
            val queries = database.read.queriesQueries
            val records =
                ids
                    .flatMap { queries.firstRecords(it).awaitAsList() }
                    .associate { it.transaction_id to it.record_id }
            val descriptions =
                ids
                    .flatMap { queries.transactionsByIds(it).awaitAsList() }
                    .associate { it.id to it.description }
            val names = accountNames()
            val categories = categories().associateBy { it.id }
            val named = categories.values.groupBy { plain(it.name) }
            // The newest source comes last, so its words are the ones that stay.
            val said =
                ids
                    .flatMap { queries.bankCategories(BANK_CATEGORY, it).awaitAsList() }
                    .associate { it.transaction_id to (it.value_ to it.said_by) }
            found.map { [key, payments] ->
                UnexplainedGroup(
                    names.of(key.first),
                    key.second,
                    payments
                        .asReversed()
                        .mapNotNull { item ->
                            val record = records[item.payment.transaction] ?: return@mapNotNull null
                            UnexplainedPayment(
                                item.payment.transaction,
                                record,
                                item.payment.date,
                                descriptions[item.payment.transaction].orEmpty(),
                                read.asset(item.asset),
                                item.amount,
                                item.paidBefore,
                            )
                        },
                    suggestions[key.first]?.let(categories::get)?.let { CategoryName(it.id, it.name) },
                    bankCategory(payments.asReversed().mapNotNull { said[it.payment.transaction] }, named),
                )
            }
        }

    /**
     * What is said of most of a group's payments, the newest of the most common first. [named] is every category by its
     * name, as only a name that one category has is offered.
     */
    private fun bankCategory(
        newestFirst: List<Pair<String, String>>,
        named: Map<String, List<CategoryNode>>,
    ): BankCategory? {
        val [words, saidBy] =
            newestFirst
                .groupBy { plain(it.first) }
                .values
                .maxByOrNull { it.size }
                ?.first()
                ?: return null
        val category = named[plain(words)]?.singleOrNull()
        return BankCategory(words, saidBy, category?.let { CategoryName(it.id, it.name) })
    }

    /** "eating_out" and "Eating out" are one name. */
    private fun plain(name: String): String = name.replace('_', ' ').trim().lowercase()

    /** Linked refunds and payslips aren't among the payments without a category. */
    private fun Payment.isUnexplained(
        span: DateSpan?,
        payslips: Set<Long>,
    ): Boolean {
        if (refund || transaction in payslips) return false
        return span == null || date in span
    }

    /** What may be missing from the figures of [span]. */
    suspend fun gaps(
        span: DateSpan,
        people: Set<Long> = emptySet(),
    ): SpendingGaps =
        database.transactionWithResult {
            val queries = database.read.queriesQueries
            val everyone = database.repositories.accounts.ownAccounts()
            val own = if (people.isEmpty()) everyone else database.repositories.accounts.accountsOwnedBy(people)
            val owned =
                if (people.isEmpty()) {
                    emptySet()
                } else {
                    queries
                        .everyOwner()
                        .awaitAsList()
                        .map { it.account_id }
                        .toSet()
                }
            val outside = everyone - own
            val latest = queries.latestPaymentDay(span.to.toString()).awaitAsOne()
            val names = accountNames()
            val stated = queries.accountsWithStatements().awaitAsList().toSet()
            val accounts =
                if (latest.isEmpty()) {
                    emptyList()
                } else {
                    val end = LocalDate.parse(latest)
                    queries.accountSpans().awaitAsList().mapNotNull { row ->
                        if (row.account_id !in own || row.account_id !in stated) return@mapNotNull null
                        val first = LocalDate.parse(row.first_date)
                        val last = LocalDate.parse(row.last_date)
                        val name = names.of(AccountKey.Linked(row.account_id))
                        when {
                            first > span.from && first <= span.to -> DataGap(name, first, endsEarly = false)
                            last < end.minus(NOT_BEHIND) && last >= span.from.minus(LONG_UNUSED) -> DataGap(name, last, endsEarly = true)
                            else -> null
                        }
                    }
                }
            SpendingGaps(
                accounts.sortedBy { it.account.name.lowercase() },
                queries.setAsideEvents(span.from.toString(), span.to.toString()).awaitAsOne().toInt(),
                if (people.isEmpty()) 0 else outside.count { it !in owned },
                if (people.isEmpty()) 0 else outside.count { it in owned },
            )
        }

    /** The latest day up to [day] that has a payment, or else the earliest after it. Null with no payments at all. */
    suspend fun paymentDayNear(day: LocalDate): LocalDate? {
        val queries = database.read.queriesQueries
        val before = queries.latestPaymentDay(day.toString()).awaitAsOne()
        val found = before.ifEmpty { queries.earliestPaymentDay(day.toString()).awaitAsOne() }
        return found.ifEmpty { null }?.let(LocalDate::parse)
    }

    /** One transaction that changed what we hold. */
    private class Payment(
        val transaction: Long,
        val date: LocalDate,
        val legs: List<Leg>,
        val moved: Map<AssetKey, BigDecimal>,
        val category: Long?,
        val refund: Boolean,
        val own: Set<Long>,
    ) {
        /**
         * Who was on the other side: of several, the one that got the most. Paid in another currency, as abroad, it is who
         * got that.
         */
        fun other(
            asset: AssetKey,
            change: BigDecimal,
        ): AccountKey {
            val across =
                legs
                    .filter { it.account.id() !in own }
                    .filter { if (change < BigDecimal.ZERO) it.amount > BigDecimal.ZERO else it.amount < BigDecimal.ZERO }
            val same = across.filter { it.asset == asset }
            return same.ifEmpty { across }.maxByOrNull { it.amount.abs() }?.account ?: AccountKey.Named(UNIDENTIFIED_ACCOUNT)
        }
    }

    private class Leg(
        val account: AccountKey,
        val asset: AssetKey,
        val amount: BigDecimal,
    )

    private class Found(
        val payment: Payment,
        val asset: AssetKey,
        val amount: BigDecimal,
        val paidBefore: Boolean,
    )

    private class Read(
        /** Oldest first. */
        val payments: List<Payment>,
        private val assets: Map<AssetKey, AssetName>,
    ) {
        fun asset(key: AssetKey): AssetName = assets.getValue(key)
    }

    private class Sum {
        var payments = 0
        var cameIn = BigDecimal.ZERO
        var wentOut = BigDecimal.ZERO
        var refunded = BigDecimal.ZERO

        /** A refund is taken off what went out. */
        fun add(
            change: BigDecimal,
            refund: Boolean,
        ) {
            if (change < BigDecimal.ZERO) {
                wentOut -= change
            } else if (refund) {
                wentOut -= change
                refunded += change
            } else {
                cameIn += change
            }
        }
    }

    private suspend fun read(
        span: DateSpan,
        people: Set<Long>,
    ): Read {
        val own =
            if (people.isEmpty()) {
                database.repositories.accounts.ownAccounts()
            } else {
                database.repositories.accounts
                    .accountsOwnedBy(people)
            }
        val queries = database.read.queriesQueries
        val fees = database.feeAccountsInForce().values.toSet()
        val categories = queries.everyTransactionCategory().awaitAsList().associate { it.transaction_id to it.category_id }
        val refunds = queries.everyRefund().awaitAsList().toSet()
        val known =
            queries.everyAsset().awaitAsList().associate {
                it.id to
                    AssetName(
                        AssetKey.Linked(it.id),
                        it.symbol,
                        it.kind.ifEmpty { null },
                        it.decimals.takeIf { decimals -> decimals >= 0 }?.toInt(),
                    )
            }
        val assets = mutableMapOf<AssetKey, AssetName>()
        val payments = mutableListOf<Payment>()
        val transactions =
            queries
                .periodLegs(span.from.toString(), span.to.toString())
                .awaitAsList()
                .groupBy { it.transaction_id }
        for ([transaction, rows] in transactions) {
            if (rows.none { it.account_id in own }) continue
            val counted =
                rows.map { CountedAmount(it.account_id, assetKey(it.asset_id, it.asset), BigDecimal(it.amount)) }
            for (row in rows) {
                val key = assetKey(row.asset_id, row.asset)
                if (key !in assets) assets[key] = row.asset_id?.let(known::get) ?: AssetName(key, row.asset)
            }
            payments +=
                Payment(
                    transaction,
                    LocalDate.parse(rows.first().event_date),
                    rows.mapIndexed { index, row ->
                        Leg(accountKey(row.account_id, row.account), counted[index].asset, counted[index].amount)
                    },
                    moved(counted, own, fees),
                    categories[transaction],
                    transaction in refunds,
                    own,
                )
        }
        return Read(payments, assets)
    }

    /** The lines and the pay of [payments]. A payment among [payslips] that has no category is pay. */
    private suspend fun totals(
        read: Read,
        payments: List<Payment>,
        payslips: Map<Long, Payslip>,
    ): Pair<List<SpendingLine>, List<SpendingPay>> {
        val sums = mutableMapOf<Pair<Long?, AssetKey>, Sum>()
        val jobs = mutableMapOf<Pair<String, AssetKey>, MutableList<Pair<Payment, Payslip>>>()
        for (payment in payments) {
            val payslip = payslips[payment.transaction]?.takeIf { payment.category == null }
            for ([asset, change] in payment.moved) {
                if (change.compareTo(BigDecimal.ZERO) == 0) continue
                if (payslip != null && change > BigDecimal.ZERO) {
                    jobs.getOrPut(payslip.subject to asset) { mutableListOf() } += payment to payslip
                } else {
                    val sum = sums.getOrPut(payment.category to asset) { Sum() }
                    sum.payments++
                    sum.add(change, payment.refund)
                }
            }
        }
        val names = if (jobs.isEmpty()) null else accountNames()
        val pay =
            jobs.map { [key, items] ->
                val [subject, asset] = key
                val into = mutableMapOf<AccountKey, BigDecimal>()
                for ([payment, _] in items) {
                    for (leg in payment.legs) {
                        if (leg.account.id() !in payment.own || leg.asset != asset) continue
                        into[leg.account] = (into[leg.account] ?: BigDecimal.ZERO) + leg.amount
                    }
                }
                SpendingPay(
                    subject,
                    jobParts(subject).first,
                    read.asset(asset),
                    items.addUp { [_, slip] -> slip.gross ?: BigDecimal.ZERO },
                    items.addUp { [_, slip] -> slip.deductions },
                    into
                        .map { [account, amount] -> checkNotNull(names).of(account) to amount }
                        .sortedByDescending { it.second },
                    items.map { it.first.transaction },
                )
            }
        val lines =
            sums
                .map { [key, sum] -> SpendingLine(key.first, read.asset(key.second), sum.cameIn, sum.wentOut, sum.refunded, sum.payments) }
                .sortedWith(compareBy({ it.category ?: Long.MAX_VALUE }, { it.asset.symbol }))
        return lines to pay.sortedBy { it.subject }
    }

    private class Names(
        private val known: Map<Long, String>,
        private val told: Map<Long, String>,
    ) {
        fun of(account: AccountKey): AccountName =
            when (account) {
                is AccountKey.Linked -> AccountName(account, known[account.id].orEmpty(), told[account.id].orEmpty())
                is AccountKey.Named -> AccountName(account, account.name)
                is AccountKey.Comparison -> AccountName(account, "")
            }
    }

    private suspend fun accountNames(): Names =
        Names(
            database.read.queriesQueries
                .allAccountNames()
                .awaitAsList()
                .associate { it.id to it.name },
            database.repositories.accounts.toldApart(),
        )
}

private fun AccountKey.id(): Long? = (this as? AccountKey.Linked)?.id

/** One amount of a transaction as Spending and the totals of a list add it up. */
internal class CountedAmount(
    val account: Long?,
    val asset: AssetKey,
    val amount: BigDecimal,
)

/**
 * How a transaction changed what we hold, in each asset. Moving money between our own accounts isn't spending it, and of an
 * exchange only the fees were spent.
 */
internal fun moved(
    legs: List<CountedAmount>,
    own: Set<Long>,
    fees: Set<Long>,
): Map<AssetKey, BigDecimal> {
    fun sums(amounts: List<Pair<AssetKey, BigDecimal>>): Map<AssetKey, BigDecimal> =
        amounts.groupingBy { it.first }.fold(BigDecimal.ZERO) { total, [_, amount] -> total + amount }
    val changes = sums(legs.filter { it.account in own }.map { it.asset to it.amount })
    val exchange = changes.values.any { it > BigDecimal.ZERO } && changes.values.any { it < BigDecimal.ZERO }
    return if (exchange) sums(legs.filter { it.account in fees }.map { it.asset to -it.amount }) else changes
}

/** Adds [change] to what went out or came in: a [refund] is taken off what went out. */
internal fun <K> addSpent(
    change: BigDecimal,
    refund: Boolean,
    key: K,
    cameIn: MutableMap<K, BigDecimal>,
    wentOut: MutableMap<K, BigDecimal>,
) {
    when {
        change < BigDecimal.ZERO || (refund && change > BigDecimal.ZERO) -> wentOut[key] = (wentOut[key] ?: BigDecimal.ZERO) - change
        change > BigDecimal.ZERO -> cameIn[key] = (cameIn[key] ?: BigDecimal.ZERO) + change
    }
}
