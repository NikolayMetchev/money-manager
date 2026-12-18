package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Preserves each affected decision before a new reading drops its line. */
suspend fun MoneyManagerDatabase.dropCorrectedLine(
    lineId: Long,
    changeId: Long,
    snapshot: String,
) {
    this.transaction {
        val ledger = ledgerQueries
        val decisions = decisionsQueries
        val line = ledger.lineById(lineId).awaitAsOne()
        val rows = ledger.lineRows(lineId).awaitAsList()
        val cells = ledger.lineCells(lineId).awaitAsList()
        for ([decisionId, details] in decisions.lineDecisionDetails(lineId).awaitAsList().groupBy { it.decision_id }) {
            decisions.linkDecisionSource(decisionId, line.source_id)
            val sources = decisions.decisionSources(decisionId).awaitAsList()
            val content =
                buildJsonObject {
                    put("lineId", lineId)
                    put("recordId", line.record_id)
                    put("account", line.account)
                    put("asset", line.asset)
                    put("originalAmount", line.amount)
                    put("standing", line.standing)
                    put("context", Json.parseToJsonElement(snapshot))
                    putJsonArray("sources") { sources.forEach { add(JsonPrimitive(it)) } }
                    putJsonArray("details") {
                        details.forEach { detail ->
                            addJsonObject {
                                put("kind", detail.kind)
                                put("value", detail.detail)
                            }
                        }
                    }
                    putJsonArray("rows") {
                        rows.forEach { row ->
                            addJsonObject {
                                put("sheet", row.sheet)
                                put("row", row.row_number)
                            }
                        }
                    }
                    putJsonArray("cells") {
                        cells.forEach { cell ->
                            addJsonObject {
                                put("sheet", cell.sheet)
                                put("row", cell.row_number)
                                put("column", cell.column_number)
                            }
                        }
                    }
                }
            decisions.saveUnpairedDecision(decisionId, changeId, content.toString())
            decisions.clearAmountTarget(decisionId)
            decisions.clearAccountTarget(decisionId)
            decisions.clearAssetTarget(decisionId)
            decisions.clearUseLineTarget(decisionId)
            decisions.clearRecordTarget(decisionId)
        }
        decisions.deleteCorrectedLine(lineId)
        ledger.renewMark()
    }
}

/** Erasure retains decision withdrawals and removes their source-specific details and snapshots. */
suspend fun MoneyManagerDatabase.eraseSourceWithHistory(
    source: Long,
    change: Long,
) {
    this.transaction {
        decisionsQueries.withdrawSourceDecisions(change, source)
        sourceLifecycleQueries.unlinkSourceHistory(source)
        sourceLifecycleQueries.eraseSource(source)
        ledgerQueries.renewMark()
    }
}

/** Keep the state that actually existed before this change alters the transaction. */
suspend fun MoneyManagerDatabase.preserveTransactionVersion(
    transaction: Long,
    change: Long,
) {
    val ledger = this.ledgerQueries
    val records = ledger.transactionRecords(transaction).awaitAsList()
    val legs = ledger.transactionLegs(transaction).awaitAsList()
    val lines = ledger.transactionRecordLines(transaction).awaitAsList()
    val attributes = records.associate { it.id to attributesQueries.attributesForRecord(it.id).awaitAsList() }
    val evidence = lines.associate { it.id to ledger.lineMatchLeg(it.id).awaitAsOneOrNull() }
    val content =
        buildJsonObject {
            put("date", ledger.transactionDate(transaction).awaitAsOne())
            putJsonArray("records") {
                records.forEach { record ->
                    addJsonObject {
                        put("id", record.id)
                        put("sourceId", record.source_id)
                        put("date", record.event_date)
                        put("description", record.description)
                        putJsonArray("attributes") {
                            attributes.getValue(record.id).forEach { attribute ->
                                addJsonObject {
                                    put("name", attribute.name)
                                    put("value", attribute.value_)
                                }
                            }
                        }
                    }
                }
            }
            putJsonArray("legs") {
                legs.forEach { leg ->
                    addJsonObject {
                        put("id", leg.id)
                        put("account", leg.account)
                        put("asset", leg.asset)
                        put("amount", leg.amount)
                    }
                }
            }
            putJsonArray("lines") {
                lines.forEach { line ->
                    addJsonObject {
                        put("id", line.id)
                        put("recordId", line.record_id)
                        put("standing", line.standing)
                        put("account", line.account)
                        put("asset", line.asset)
                        put("amount", line.amount)
                        evidence[line.id]?.let { put("legId", it) }
                    }
                }
            }
        }
    decisionsQueries.saveTransactionVersion(transaction, change, content.toString())
    for (source in records.map { it.source_id }.distinct()) {
        decisionsQueries.linkTransactionVersionSource(transaction, change, source)
    }
}
