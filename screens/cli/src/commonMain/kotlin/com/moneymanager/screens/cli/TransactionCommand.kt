package com.moneymanager.screens.cli

import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.UsageError
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.types.long
import com.moneymanager.core.queries.DetailQueries
import com.moneymanager.core.queries.LineEvidence
import com.moneymanager.core.queries.RecordDetail
import com.moneymanager.core.queries.SourceSummary
import com.moneymanager.core.queries.TransactionDetail
import kotlinx.serialization.Serializable

@Serializable
internal data class TransactionDetailJson(
    val id: Long,
    val date: String,
    val description: String,
    val voidReason: String?,
    val category: CategoryJson?,
    val attributes: List<IdentifierJson>,
    val legs: List<LegDetailJson>,
    val records: List<RecordJson>,
)

@Serializable
internal data class CategoryJson(
    val id: Long,
    val name: String,
)

@Serializable
internal data class LegDetailJson(
    val id: Long,
    val accountId: Long?,
    val account: String,
    val assetId: Long?,
    val asset: String,
    val amount: String,
    /** How an amount that no source states was worked out, or null. */
    val workedOut: String?,
    val parts: List<PartJson>,
    /** Why: every line that supports this amount, down to where it was read. */
    val why: List<EvidenceJson>,
)

@Serializable
internal data class PartJson(
    val description: String,
    val amount: String,
)

@Serializable
internal data class SourceJson(
    val id: Long,
    /** `file`, `download`, `catalogue` or `typed`. */
    val kind: String,
    val name: String,
    val producedAt: String,
    val strategy: String?,
    val institution: String?,
    val comparison: String?,
    val removed: Boolean,
)

@Serializable
internal data class EvidenceJson(
    val lineId: Long,
    val standing: String,
    val description: String,
    val source: SourceJson,
    val rows: List<RowJson>,
    val items: List<ItemJson>,
)

@Serializable
internal data class RowJson(
    val sheet: Long,
    val row: Long,
    val cells: List<CellJson>,
)

@Serializable
internal data class CellJson(
    val column: Long,
    val value: String,
    /** The line was read from this cell. */
    val used: Boolean,
)

@Serializable
internal data class ItemJson(
    val url: String,
    val path: String,
    val json: String,
)

@Serializable
internal data class RecordJson(
    val id: Long,
    val date: String,
    val description: String,
    val source: SourceJson,
    val lines: List<RecordLineJson>,
)

/** What a source says, in its own words. [legId] is the amount of the transaction that it supports. */
@Serializable
internal data class RecordLineJson(
    val id: Long,
    val standing: String,
    val account: String,
    val asset: String,
    val amount: String,
    val legId: Long?,
)

/** `mm transaction`: one transaction with its amounts, what each source says, and why. */
internal class TransactionCommand : SuspendingCliktCommand(name = "transaction") {
    private val runtime by requireObject<CliRuntime>()
    private val id by argument("ID", help = "The transaction's id, as `transactions` prints it").long()

    override fun help(context: Context): String = "Show one transaction, what its sources say, and why"

    override suspend fun run() {
        val detail =
            runtime.database.use { ledger ->
                val queries = DetailQueries(ledger.database)
                queries.transaction(id)?.let { found ->
                    found.toJson(found.legs.associate { it.leg.id to queries.evidence(it.leg.id) })
                }
            } ?: throw UsageError("No transaction $id")
        runtime.output.emit(detail, TransactionDetailJson.serializer()) { it.toText() }
    }
}

private fun TransactionDetail.toJson(evidence: Map<Long, List<LineEvidence>>) =
    TransactionDetailJson(
        id = id,
        date = date,
        description = description,
        voidReason = voidReason,
        category = category?.let { CategoryJson(it.id, it.name) },
        attributes = attributes.map { it.toJson() },
        legs =
            legs.map { detail ->
                val leg = detail.leg
                LegDetailJson(
                    leg.id,
                    leg.account.key.id,
                    leg.account.name,
                    leg.asset.key.id,
                    leg.asset.symbol,
                    leg.amount.toString(),
                    detail.workedOut,
                    detail.parts.map { PartJson(it.description, it.amount.toString()) },
                    evidence[leg.id].orEmpty().map { it.toJson() },
                )
            },
        records = records.map { it.toJson() },
    )

private fun SourceSummary.toJson() = SourceJson(id, kind.name.lowercase(), name, producedAt, strategy, institution, comparison, removed)

private fun LineEvidence.toJson() =
    EvidenceJson(
        line,
        standing.lowercase(),
        description,
        source.toJson(),
        rows.map { row -> RowJson(row.sheet, row.row, row.cells.map { CellJson(it.column, it.value, it.marked) }) },
        items.map { ItemJson(it.url, it.path, it.json) },
    )

private fun RecordDetail.toJson() =
    RecordJson(
        id,
        date,
        description,
        source.toJson(),
        lines.map { RecordLineJson(it.id, it.standing.lowercase(), it.account, it.asset, it.amount.toString(), it.leg) },
    )
