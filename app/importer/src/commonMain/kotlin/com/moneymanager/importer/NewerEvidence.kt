package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.observationmatcher.Word
import com.moneymanager.observationmatcher.plain
import kotlin.time.Instant

/** A record added or read again since a decision gives another value for the fact it settled: "a newer record says 47.3". */
data class NewerEvidence(
    val fact: ChosenFact,
    val value: String,
)

/**
 * Newer evidence doesn't overturn a decision, but it is shown (history.md, "Choosing which record to believe"). Nothing
 * is stored: it is worked out from the winning decision's change, the sources' latest changes and, for a chosen record,
 * whether the newer source was produced after the chosen one. Deciding again starts from a later change, which clears it.
 */
suspend fun LedgerDatabase.newerEvidence(transaction: Long): List<NewerEvidence> {
    val decided = this.decisionsInForce()
    val found = mutableListOf<NewerEvidence>()
    for (leg in this.read.ledgerQueries
        .transactionLegsWithAccounts(transaction)
        .awaitAsList()) {
        val lines =
            this.read.ledgerQueries
                .legLines(leg.id)
                .awaitAsList()
        val corrections = lines.mapNotNull { decided.amounts[it.id]?.let { amount -> Decision(amount.word, null) } }
        val choices =
            lines.mapNotNull { line -> this.choiceOf(decided, line.record_id, ChosenFact.AMOUNT)?.let { Decision(it, line.source_id) } }
        val winning = (corrections + choices).maxByOrNull { it.word } ?: continue
        val amount = BigDecimal(leg.amount)
        lines
            .filter { BigDecimal(it.amount).compareTo(amount) != 0 && this.newer(it.source_id, winning) }
            .forEach { found += NewerEvidence(ChosenFact.AMOUNT, BigDecimal(it.amount).plain()) }
    }
    val records =
        this.read.ledgerQueries
            .transactionRecords(transaction)
            .awaitAsList()
    val stored =
        this.read.ledgerQueries
            .transaction(transaction)
            .awaitAsOne()
    for (fact in listOf(ChosenFact.DATE, ChosenFact.DESCRIPTION)) {
        val typed =
            records.mapNotNull { record ->
                val facts = decided.records[record.id]
                (if (fact == ChosenFact.DATE) facts?.time else facts?.description)?.let { Decision(it.word, null) }
            }
        val chosen = records.mapNotNull { record -> this.choiceOf(decided, record.id, fact)?.let { Decision(it, record.source_id) } }
        val winning = (typed + chosen).maxByOrNull { it.word } ?: continue
        val value = if (fact == ChosenFact.DATE) stored.event_date else stored.description
        records
            .map { it.source_id to if (fact == ChosenFact.DATE) it.event_date else it.description }
            .filter { [source, said] -> said != value && said.isNotBlank() && this.newer(source, winning) }
            .forEach { [_, said] -> found += NewerEvidence(fact, said) }
    }
    return found.distinct()
}

/** A decision, and the source of the record it chose, if it chose one. */
private class Decision(
    val word: Word,
    val reliedOn: Long?,
)

private suspend fun LedgerDatabase.newer(
    source: Long,
    decision: Decision,
): Boolean {
    val decidedAt =
        this.read.decisionsQueries
            .decisionChange(decision.word.age)
            .awaitAsOne()
    val changed =
        this.read.ledgerQueries
            .sourceLastChange(source)
            .awaitAsOne()
            .change_id ?: return false
    if (changed <= decidedAt || source == decision.reliedOn) return false
    val reliedOn = decision.reliedOn ?: return true
    return producedAt(source) > producedAt(reliedOn)
}

private suspend fun LedgerDatabase.producedAt(source: Long): Instant =
    Instant.parse(
        this.read.ledgerQueries
            .sourceProducedAt(source)
            .awaitAsOne(),
    )

private suspend fun LedgerDatabase.choiceOf(
    decided: DecisionsInForce,
    record: Long,
    fact: ChosenFact,
): Word? =
    this.read.ledgerQueries
        .recordLines(record)
        .awaitAsList()
        .mapNotNull { decided.chosen[it.id]?.get(fact) }
        .maxOrNull()
