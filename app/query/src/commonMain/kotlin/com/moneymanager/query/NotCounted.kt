package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.domain.model.accounts.assetKey

/** The reason of an event that waits because what it was written in could be several assets. */
const val UNRESOLVED_ASSET = "Unresolved asset"

/** What one record of an event that isn't counted says was paid. */
data class NotCountedAmount(
    val source: String,
    /** With the sign that the record gives it. */
    val amount: BigDecimal,
    /** The asset's symbol, or what the record wrote where no asset is known. */
    val asset: String,
)

/** An event that was read and isn't counted yet, as a list shows it at its date. It has no transaction. */
data class NotCounted(
    /** The event's oldest record, by which it is found. */
    val record: Long,
    val reason: String,
    val date: String,
    val description: String,
    /** The accounts that its records' lines name. */
    val accounts: List<String>,
    /** What each record says of its own account. */
    val amounts: List<NotCountedAmount>,
)

private class Line(
    val account: Long?,
    val accountName: String,
    val assetKey: AssetKey,
    val symbol: String,
    val amount: BigDecimal,
    val own: Boolean,
)

private class Waiting(
    val event: Long,
    val reason: String,
    val date: String,
    val description: String,
    val descriptions: List<String>,
    val sources: Set<Long>,
    val records: List<Long>,
    val lines: Map<Long, List<Line>>,
)

/**
 * The events that aren't counted and fit [filter], newest first. They are all read, as each of them waits for a person.
 * A filter by category or detail keeps none, as only a transaction has those.
 */
suspend fun TransactionQueries.notCounted(filter: TransactionFilter = TransactionFilter()): List<NotCounted> =
    database.transactionWithResult {
        if (filter.category != null || filter.attribute != null) return@transactionWithResult emptyList()
        val records =
            database.read.queriesQueries
                .setAsideList(Long.MAX_VALUE)
                .awaitAsList()
        if (records.isEmpty()) return@transactionWithResult emptyList()
        val lines =
            records
                .map { it.record_id }
                .chunked(IN_LIMIT)
                .flatMap {
                    database.read.queriesQueries
                        .questionLines(it)
                        .awaitAsList()
                }.groupBy({ it.record_id }) {
                    Line(
                        it.account_id,
                        it.account_name ?: it.account,
                        assetKey(it.asset_id, it.asset),
                        it.symbol ?: it.asset,
                        BigDecimal(it.amount),
                        own = it.standing == "OWN",
                    )
                }
        val events =
            records.groupBy { it.event_record_id }.map { [event, of] ->
                val first = of.firstOrNull { it.record_id == event } ?: of.first()
                Waiting(
                    event,
                    first.reason,
                    first.event_date,
                    first.description,
                    of.map { it.description },
                    of.mapTo(mutableSetOf()) { it.source_id },
                    of.map { it.record_id },
                    lines,
                )
            }
        val owned = if (filter.people.isEmpty()) emptySet() else database.repositories.accounts.accountsOwnedBy(filter.people)
        val sources = SourceQueries(database)
        val names = mutableMapOf<Long, String>()
        val sourceOf = records.associate { it.record_id to it.source_id }
        events
            .filter { it.fits(filter, owned) }
            .sortedWith(compareByDescending<Waiting> { it.date }.thenByDescending { it.event })
            .map { event ->
                NotCounted(
                    event.event,
                    event.reason,
                    event.date,
                    event.description,
                    event.records
                        .flatMap { event.linesOf(it) }
                        .map { it.accountName }
                        .filter { it.isNotEmpty() }
                        .distinct(),
                    event.records.flatMap { record ->
                        val source = sourceOf.getValue(record)
                        val name = names.getOrPut(source) { sources.require(source).called() }
                        event.linesOf(record).filter { it.own }.map { NotCountedAmount(name, it.amount, it.symbol) }
                    },
                )
            }
    }

private fun Waiting.linesOf(record: Long): List<Line> = lines[record].orEmpty()

private fun Waiting.fits(
    filter: TransactionFilter,
    owned: Set<Long>,
): Boolean {
    val all = records.flatMap { linesOf(it) }
    val text = filter.text.trim()
    val day = date
    return (filter.from == null || day >= filter.from.toString()) &&
        (filter.to == null || day <= filter.to.toString()) &&
        (filter.source == null || filter.source in sources) &&
        (filter.people.isEmpty() || all.any { it.account in owned }) &&
        (text.isEmpty() || says(text, all)) &&
        all.any { line ->
            val size = line.amount.abs()
            (filter.account == null || line.isOn(filter.account)) &&
                (filter.asset == null || line.assetKey == filter.asset) &&
                (filter.atLeast == null || size >= filter.atLeast) &&
                (filter.atMost == null || size <= filter.atMost)
        }
}

private fun Waiting.says(
    text: String,
    all: List<Line>,
): Boolean {
    val size = typedSize(text)
    return (descriptions + all.map { it.accountName }).any { it.contains(text, ignoreCase = true) } ||
        (size != null && all.any { it.amount.abs().compareTo(size) == 0 })
}

private fun Line.isOn(key: AccountKey): Boolean =
    when (key) {
        is AccountKey.Linked -> account == key.id
        is AccountKey.Named -> account == null && accountName == key.name
        is AccountKey.Comparison -> false
    }
