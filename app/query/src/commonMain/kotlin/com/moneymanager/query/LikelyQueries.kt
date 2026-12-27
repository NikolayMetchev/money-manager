package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.importer.suggestions
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.math.abs

private const val MOST_LIKELY = 10

/** How far off in days, at most, a payment may be to be offered as the same. */
private const val MATCH_DAYS = 31

/** An amount within a twentieth is nearly the same. */
private val NEARLY = BigDecimal("0.05")

data class LikelyRow(
    val row: TransactionRow,
    /** It is of exactly the amount that is looked for. */
    val exact: Boolean,
    /** How many days after the transaction that is looked for it was; before it is negative. */
    val days: Int,
    /** For a purchase, what of it has been refunded already. */
    val refunded: BigDecimal = BigDecimal.ZERO,
)

/** Why a transaction may be the same payment as another, the likeliest first. */
enum class Likeness { SUGGESTED, SAME_AMOUNT, NEAR_AMOUNT }

data class LikelyMatch(
    val transaction: Long,
    val likeness: Likeness,
    /** How many days after the transaction that is looked for it was; before it is negative. */
    val days: Int,
)

/** What may belong with a transaction, found by date, asset and amount without matching everything. */
class LikelyQueries(
    private val database: LedgerDatabase,
) {
    private val transactions = TransactionQueries(database)

    /**
     * The purchases that [refund] may refund: earlier payments to where the money came back from, of at least its amount
     * after their other refunds, or one of exactly that amount from where it came back to.
     */
    suspend fun purchases(refund: Long): List<LikelyRow> {
        val row = transactions.rowsOf(listOf(refund)).singleOrNull() ?: return emptyList()
        val date = LocalDate.parse(row.date)
        val back = row.legs.filter { it.amount > BigDecimal.ZERO }
        val from = row.legs.filter { it.amount < BigDecimal.ZERO }
        val own = row.changes.filter { it.value > BigDecimal.ZERO }
        val found = mutableListOf<LikelyRow>()
        for (change in own) {
            val asset = change.asset.key
            val amount = change.value
            // Paid to where it came back from.
            for (shop in from.filter { it.asset.key == asset }) {
                found +=
                    earlier(refund, date, TransactionFilter(shop.account.key, to = date, asset = asset)) { purchase ->
                        purchase.legs.any { it.account.key == shop.account.key && it.asset.key == asset && it.amount >= amount }
                    }
            }
            // A payment that the bank returned: exactly that amount, out of the account that it came back to.
            for (mine in back.filter { it.asset.key == asset }) {
                val filter = TransactionFilter(mine.account.key, to = date, asset = asset, atLeast = amount, atMost = amount)
                found +=
                    earlier(refund, date, filter) { purchase ->
                        purchase.legs.any { it.account.key == mine.account.key && it.amount.compareTo(-amount) == 0 }
                    }
            }
        }
        val amount = own.firstOrNull()?.value ?: return emptyList()
        return found
            .distinctBy { it.row.id }
            .mapNotNull { likely -> remaining(likely, amount) }
            .sortedWith(compareBy<LikelyRow> { !it.exact }.thenBy { abs(it.days) }.thenBy { it.row.id })
            .take(MOST_LIKELY)
    }

    /**
     * What [transaction] may be joined with: what matching suggests, then payments of the same amount, then of nearly the
     * same, each within a month and the nearest first. Nothing is matched again.
     */
    suspend fun matches(transaction: Long): List<LikelyMatch> {
        val row = transactions.rowsOf(listOf(transaction)).singleOrNull() ?: return emptyList()
        val date = LocalDate.parse(row.date)

        fun match(
            other: TransactionRow,
            likeness: Likeness,
        ) = LikelyMatch(other.id, likeness, date.daysUntil(LocalDate.parse(other.date)))

        val found = suggested(transaction).map { match(it, Likeness.SUGGESTED) }.toMutableList()
        for ([asset, size] in row.legs.map { it.asset.key to it.amount.abs() }.distinct()) {
            val margin = size * NEARLY
            val filter =
                TransactionFilter(
                    from = date.minus(DatePeriod(days = MATCH_DAYS)),
                    to = date.plus(DatePeriod(days = MATCH_DAYS)),
                    asset = asset,
                    atLeast = size - margin,
                    atMost = size + margin,
                )
            for (other in transactions.page(filter, IN_LIMIT).rows) {
                if (other.voidReason != null) continue
                val exact = other.legs.any { it.asset.key == asset && it.amount.abs().compareTo(size) == 0 }
                found += match(other, if (exact) Likeness.SAME_AMOUNT else Likeness.NEAR_AMOUNT)
            }
        }
        return found
            .filter { it.transaction != transaction }
            .sortedWith(compareBy<LikelyMatch> { it.likeness }.thenBy { abs(it.days) }.thenBy { it.transaction })
            .distinctBy { it.transaction }
            .take(MOST_LIKELY)
    }

    /** The transactions of the records that matching asks about together with one of [transaction]. */
    private suspend fun suggested(transaction: Long): List<TransactionRow> {
        val own =
            database.read.ledgerQueries
                .transactionRecords(transaction)
                .awaitAsList()
                .map { it.id }
                .toSet()
        val others =
            database
                .suggestions()
                .matches
                .filter { suggestion -> suggestion.records.any { it in own } }
                .flatMap { it.records }
                .filter { it !in own }
                .mapNotNull {
                    database.read.ledgerQueries
                        .recordTransaction(it)
                        .awaitAsOneOrNull()
                }
        return transactions.rowsOf(others.distinct()).filter { it.voidReason == null }
    }

    /** The decisions that say that a record of [records] and one of [others] are not one payment. */
    suspend fun toldApart(
        records: List<Long>,
        others: List<Long>,
    ): List<Long> =
        database.read.decisionsQueries
            .sameEventsInForce()
            .awaitAsList()
            .filter { said ->
                said.same == 0L &&
                    (
                        (said.record_id in records && said.other_record_id in others) ||
                            (said.record_id in others && said.other_record_id in records)
                    )
            }.map { it.decision_id }

    private suspend fun earlier(
        refund: Long,
        date: LocalDate,
        filter: TransactionFilter,
        fits: (TransactionRow) -> Boolean,
    ): List<LikelyRow> =
        transactions
            .page(filter, IN_LIMIT)
            .rows
            .filter { it.id != refund && it.voidReason == null && fits(it) }
            .map { LikelyRow(it, exact = false, date.daysUntil(LocalDate.parse(it.date))) }

    /** Null if less is left of the purchase than [amount] after what has refunded it. */
    private suspend fun remaining(
        likely: LikelyRow,
        amount: BigDecimal,
    ): LikelyRow? {
        val paid =
            likely.row.changes
                .filter { it.value < BigDecimal.ZERO }
                .maxOfOrNull { it.value.abs() } ?: return likely
        val refunded =
            transactions
                .rowsOf(DetailQueries(database).transaction(likely.row.id)?.refunds.orEmpty())
                .flatMap { it.changes }
                .filter { it.value > BigDecimal.ZERO }
                .fold(BigDecimal.ZERO) { total, change -> total + change.value }
        if (paid - refunded < amount) return null
        val exact = paid.compareTo(amount) == 0
        return likely.copy(exact = exact, refunded = refunded)
    }
}
