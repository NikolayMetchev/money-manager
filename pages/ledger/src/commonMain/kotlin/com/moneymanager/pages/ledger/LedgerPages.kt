package com.moneymanager.pages.ledger

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase

data class AccountBalance(
    val account: String,
    val asset: String,
    val amount: BigDecimal,
)

data class TransactionSummary(
    val id: Long,
    val date: String,
    val descriptions: List<String>,
)

data class TransactionLeg(
    val id: Long,
    val account: String,
    val asset: String,
    val amount: String,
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

data class LineEvidence(
    val file: String,
    val description: String,
    val standing: String,
    val rows: List<EvidenceRow>,
)

class LedgerPages(
    private val database: MoneyManagerDatabase,
) {
    suspend fun accounts(): List<AccountBalance> =
        database.ledgerQueries.allCountedLegs().awaitAsList().groupBy { it.account to it.asset }.map { [holding, legs] ->
            val [account, asset] = holding
            val amount = legs.fold(BigDecimal.ZERO) { total, leg -> total + BigDecimal(leg.amount) }
            AccountBalance(account, asset, amount)
        }

    suspend fun transactions(account: String): List<TransactionSummary> =
        database.ledgerQueries.transactionsForAccount(account).awaitAsList().groupBy { it.id }.map { [id, records] ->
            TransactionSummary(id, records.first().event_date, records.map { it.description }.filter { it.isNotBlank() })
        }

    suspend fun legs(transaction: Long): List<TransactionLeg> =
        database.ledgerQueries.transactionLegs(transaction).awaitAsList().map {
            TransactionLeg(it.id, it.account, it.asset, it.amount)
        }

    suspend fun why(leg: Long): List<LineEvidence> =
        database.transactionWithResult {
            val queries = database.ledgerQueries
            queries.evidenceLines(leg).awaitAsList().map { line ->
                val inputs =
                    queries
                        .lineCells(line.id)
                        .awaitAsList()
                        .groupBy { it.sheet to it.row_number }
                        .mapValues { [_, cells] -> cells.map { it.column_number }.toSet() }
                val rows =
                    queries.lineRows(line.id).awaitAsList().map { row ->
                        val marked = inputs[row.sheet to row.row_number].orEmpty()
                        val cells =
                            queries.rowCells(line.id, row.sheet, row.row_number).awaitAsList().map { cell ->
                                EvidenceCell(cell.column_number, cell.cell_text, cell.column_number in marked)
                            }
                        EvidenceRow(row.sheet, row.row_number, cells)
                    }
                LineEvidence(line.name, line.description, line.standing, rows)
            }
        }
}
