package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.accounts.Identifier
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.observationmatcher.fromLedgerUnits
import kotlinx.serialization.json.Json

/** Part of an amount, as an item on a receipt. It never counts by itself. */
data class Part(
    val description: String,
    val amount: BigDecimal,
)

data class LegDetail(
    val leg: LegLine,
    /** How an amount no record states was worked out. */
    val workedOut: String?,
    val parts: List<Part>,
)

data class RecordLineDetail(
    val id: Long,
    val standing: String,
    /** As the source wrote them. */
    val account: String,
    val asset: String,
    val amount: BigDecimal,
    /** The amount of the transaction that this line supports. */
    val leg: Long?,
)

data class RecordDetail(
    val id: Long,
    val date: String,
    val description: String,
    val source: SourceSummary,
    val lines: List<RecordLineDetail>,
)

data class CategoryName(
    val id: Long,
    val name: String,
)

/** A record of a transaction that a person typed, with what it says now. */
data class TypedSaid(
    val record: Long,
    val content: TypedRecord,
)

/** One line that supports an amount. */
data class SupportingLine(
    val leg: Long,
    val line: Long,
    val record: Long,
    /** It is the line of the account's own statement. */
    val own: Boolean,
)

/** The decisions in force that corrected a fact, by the record or the line that it is about. */
data class Corrections(
    val dates: Map<Long, List<Long>>,
    val descriptions: Map<Long, List<Long>>,
    val amounts: Map<Long, List<Long>>,
    val accounts: Map<Long, List<Long>>,
    val assets: Map<Long, List<Long>>,
)

data class TransactionDetail(
    val id: Long,
    val date: String,
    val description: String,
    val voidReason: String?,
    val category: CategoryName?,
    val attributes: List<Identifier>,
    val legs: List<LegDetail>,
    val records: List<RecordDetail>,
    /** The purchase that it refunds. */
    val refundOf: Long? = null,
    val refunds: List<Long> = emptyList(),
    /** The lines that are one side of an exchange. */
    val exchanged: Set<Long> = emptySet(),
    val typed: List<TypedSaid> = emptyList(),
    /** The line of each account's own statement first, then the newest. */
    val supporting: List<SupportingLine> = emptyList(),
    /** By the line that is a fee, the line of the account that paid it. */
    val feeOf: Map<Long, Long> = emptyMap(),
)

data class EvidenceCell(
    val column: Long,
    val value: String,
    val marked: Boolean,
)

data class EvidenceRow(
    val sheet: Long,
    val row: Long,
    val cells: List<EvidenceCell>,
)

/** An item of a download that a line was read from. */
data class EvidenceItem(
    val url: String,
    val path: String,
    val json: String,
)

/** Where one line that supports an amount was read: rows of a file, items of a download, or neither when typed. */
data class LineEvidence(
    val line: Long,
    val source: SourceSummary,
    val description: String,
    val standing: String,
    val rows: List<EvidenceRow>,
    val items: List<EvidenceItem>,
)

private val typedJson = Json

/** The page of one transaction, with Why. */
class DetailQueries(
    private val database: LedgerDatabase,
) {
    private val sources = SourceQueries(database)

    /** Null if there is no such transaction. */
    suspend fun transaction(id: Long): TransactionDetail? =
        database.transactionWithResult {
            val queries = database.read.queriesQueries
            val ledger = database.read.ledgerQueries
            val stored = ledger.transaction(id).awaitAsOneOrNull() ?: return@transactionWithResult null
            val workedOut = queries.legDetails(id).awaitAsList().associate { it.id to it.worked_out }
            val parts = ledger.subLegs(id).awaitAsList().groupBy({ it.leg_id }, { Part(it.description, fromLedgerUnits(it.amount)) })
            val legs =
                legLines(database, listOf(id))[id].orEmpty().map {
                    LegDetail(it, workedOut[it.id]?.ifEmpty { null }, parts[it.id].orEmpty())
                }
            val supports = queries.lineLegsOfTransaction(id).awaitAsList().associate { it.line_id to it.leg_id }
            val lines = ledger.transactionRecordLines(id).awaitAsList().groupBy { it.record_id }
            val records =
                ledger.transactionRecords(id).awaitAsList().map { record ->
                    RecordDetail(
                        record.id,
                        record.event_date,
                        record.description,
                        sources.require(record.source_id),
                        lines[record.id].orEmpty().map {
                            RecordLineDetail(it.id, it.standing, it.account, it.asset, BigDecimal(it.amount), supports[it.id])
                        },
                    )
                }
            TransactionDetail(
                stored.id,
                stored.event_date,
                stored.description,
                stored.void_reason,
                queries.categoryOfTransaction(id).awaitAsOneOrNull()?.let(CategoryNameMapper::map),
                database.read.attributesQueries
                    .transactionAttributes(id)
                    .awaitAsList()
                    .map(TransactionAttributeMapper::map),
                legs,
                records,
                database.read.transactionsQueries
                    .purchaseOfRefund(id)
                    .awaitAsOneOrNull()
                    ?.purchase_id,
                database.read.transactionsQueries
                    .refundsOfPurchase(id)
                    .awaitAsList(),
                ledger
                    .exchangedLines()
                    .awaitAsList()
                    .toSet()
                    .intersect(lines.values.flatten().mapTo(mutableSetOf()) { it.id }),
                database.read.transactionsQueries.typedRecordsOfTransaction(id).awaitAsList().map {
                    TypedSaid(it.record_id, typedJson.decodeFromString<TypedRecord>(it.content).copy(key = SourceKey(it.source_key)))
                },
                database.read.transactionsQueries
                    .linesOfTransaction(id)
                    .awaitAsList()
                    .map(SupportingLineMapper::map),
                ledger
                    .feeLines()
                    .awaitAsList()
                    .associate { it.record_line_id to it.charged_line_id }
                    .filterKeys { it in supports },
            )
        }

    /** What a person corrected in [records] and their [lines] and still holds: what "Put back" can take back. */
    suspend fun corrections(
        records: Collection<Long>,
        lines: Collection<Long>,
    ): Corrections =
        database.transactionWithResult {
            val decisions = database.read.decisionsQueries
            Corrections(
                decisions
                    .timestampsInForce()
                    .awaitAsList()
                    .filter { it.record_id in records }
                    .groupBy({ it.record_id }, { it.decision_id }),
                decisions
                    .descriptionsInForce()
                    .awaitAsList()
                    .filter { it.record_id in records }
                    .groupBy({ it.record_id }, { it.decision_id }),
                decisions
                    .amountsInForce()
                    .awaitAsList()
                    .filter { it.record_line_id in lines }
                    .groupBy({ it.record_line_id }, { it.decision_id }),
                database.read.reconciliationQueries
                    .lineAccountsInForce()
                    .awaitAsList()
                    .filter { it.record_line_id in lines }
                    .groupBy({ it.record_line_id }, { it.decision_id }),
                decisions
                    .lineAssetsInForce()
                    .awaitAsList()
                    .filter { it.record_line_id in lines }
                    .groupBy({ it.record_line_id }, { it.decision_id }),
            )
        }

    /** The category that the latest categorised payment of [account] was given. */
    suspend fun lastCategory(account: Long): CategoryName? =
        database.read.transactionsQueries
            .lastCategoryOfAccount(account)
            .awaitAsOneOrNull()
            ?.let(CategoryNameMapper::map)

    /** The names of the details that are in use. */
    suspend fun attributeNames(): List<String> =
        database.read.transactionsQueries
            .attributeNames()
            .awaitAsList()

    /** Everything about an account that isn't money, with who says each fact. Null if there is no such account. */
    suspend fun entity(account: Long): AccountAbout? = database.transactionWithResult { accountAbout(database, account) }

    /** Every line that supports [leg], down to the cells it was read from. */
    suspend fun evidence(leg: Long): List<LineEvidence> =
        database.transactionWithResult {
            database.read.queriesQueries
                .evidenceForLeg(leg)
                .awaitAsList()
                .map { read(it.id, it.source_id, it.standing, it.description) }
        }

    /** One line down to its cells, also one that no amount of ours rests on. Null if it is gone. */
    suspend fun evidenceOfLine(line: Long): LineEvidence? =
        database.transactionWithResult {
            database.read.queriesQueries
                .evidenceForLine(line)
                .awaitAsOneOrNull()
                ?.let { read(it.id, it.source_id, it.standing, it.description) }
        }

    private suspend fun read(
        line: Long,
        source: Long,
        standing: String,
        description: String,
    ): LineEvidence {
        val ledger = database.read.ledgerQueries
        val queries = database.read.queriesQueries
        val marked =
            ledger
                .lineCells(line)
                .awaitAsList()
                .groupBy { it.sheet to it.row_number }
                .mapValues { [_, cells] -> cells.map { it.column_number }.toSet() }
        val rows =
            ledger.lineRows(line).awaitAsList().map { row ->
                val inputs = marked[row.sheet to row.row_number].orEmpty()
                val cells =
                    queries.rowCellsForLine(source, row.sheet, row.row_number).awaitAsList().map {
                        EvidenceCell(it.column_number, it.cell_text, it.column_number in inputs)
                    }
                EvidenceRow(row.sheet, row.row_number, cells)
            }
        val items = queries.itemsForLine(line).awaitAsList().map { EvidenceItem(it.url, it.path, it.json) }
        return LineEvidence(line, sources.require(source), description, standing, rows, items)
    }
}
