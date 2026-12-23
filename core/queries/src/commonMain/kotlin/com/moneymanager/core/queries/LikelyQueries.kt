package com.moneymanager.core.queries

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.abs

private const val MOST_LIKELY = 10

data class LikelyRow(
    val row: TransactionRow,
    /** It is of exactly the amount that is looked for. */
    val exact: Boolean,
    /** How many days after the transaction that is looked for it was; before it is negative. */
    val days: Int,
    /** For a purchase, what of it has been refunded already. */
    val refunded: BigDecimal = BigDecimal.ZERO,
)

/** What may belong with a transaction, found by date, asset and amount without matching everything. */
class LikelyQueries(
    private val database: MoneyManagerDatabase,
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
