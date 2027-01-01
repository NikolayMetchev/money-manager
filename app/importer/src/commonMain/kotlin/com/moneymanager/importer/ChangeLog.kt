package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import co.touchlab.kermit.Logger
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision

private val logger = Logger.withTag("ChangeLog")

/**
 * Logs what [request] is about to change, before anything is written, so that a refused or surprising change can be
 * followed. A line that a decision is about is logged with the other lines its amount rests on: they can say otherwise.
 */
internal suspend fun LedgerDatabase.logAboutTo(request: ImportRequest) {
    val parts =
        request.decisions.map { "decision $it${this.explain(it)}" } +
            request.edits.map { "edit $it" } +
            request.typed.map { "typed record $it" } +
            request.sourceChanges.map { [source, change] -> "source $source: $change" } +
            request.files.map { "file ${it.batch.source}" } +
            request.downloads.map { "download ${it.batch.source}" }
    if (parts.isNotEmpty()) logger.i { "About to change:\n" + parts.joinToString("\n") { "  $it" } }
}

/** How the change that [logAboutTo] announced ended. A preview ends as READY, and nothing of it is saved. */
internal fun logOutcome(report: ImportReport) {
    logger.i { "Change ${report.status}" + report.problems.joinToString { ": $it" } }
}

private suspend fun LedgerDatabase.explain(decision: RequestDecision): String =
    when (decision) {
        is RequestDecision.CorrectAccount -> {
            val target =
                when (val account = decision.account) {
                    is AnswerAccount.Known -> "\n    to account ${this.accountName(account.account)}"
                    else -> ""
                }
            target + this.explainLine(decision.line)
        }

        is RequestDecision.CorrectAsset -> {
            this.explainLine(decision.line)
        }

        is RequestDecision.CorrectAmounts -> {
            decision.amounts.keys
                .map { this.explainLine(it) }
                .joinToString("")
        }

        is RequestDecision.Withdraw -> {
            this.explainWithdrawn(decision.decision)
        }

        else -> {
            ""
        }
    }

/** What a decision that is being taken back said, and of which lines. */
private suspend fun LedgerDatabase.explainWithdrawn(decision: Long): String =
    this.read.decisionsQueries
        .decisionDetails(decision)
        .awaitAsList()
        .map { said ->
            val what =
                when (said.kind) {
                    "ACCOUNT", "ASSET" -> this.accountName(said.detail.toLong())
                    else -> said.detail
                }
            val line = if (said.kind in LINE_KINDS) this.explainLine(said.target) else ""
            "\n    taking back ${said.kind} $what$line"
        }.joinToString("")

/** The kinds of [explainWithdrawn] whose target is a line rather than a record. */
private val LINE_KINDS = setOf("AMOUNT", "ACCOUNT", "ASSET", "USE_LINE", "EXCHANGED")

private suspend fun LedgerDatabase.accountName(id: Long): String =
    "$id ${this.read.entitiesQueries.entityName(id).awaitAsOneOrNull().orEmpty()}"

private suspend fun LedgerDatabase.explainLine(line: Long): String {
    val said = this.describeLine(line) ?: return ""
    val leg =
        this.read.ledgerQueries
            .lineMatchLeg(line)
            .awaitAsOneOrNull() ?: return "\n    on $said"
    val others =
        this.read.queriesQueries
            .evidenceForLeg(leg)
            .awaitAsList()
            .filter { it.id != line }
            .mapNotNull { this.describeLine(it.id) }
    return "\n    on $said" + others.joinToString("") { "\n    its amount also rests on $it" }
}

private suspend fun LedgerDatabase.describeLine(id: Long): String? {
    val line =
        this.read.ledgerQueries
            .lineById(id)
            .awaitAsOneOrNull() ?: return null
    val description =
        this.read.queriesQueries
            .evidenceForLine(id)
            .awaitAsOneOrNull()
            ?.description
            .orEmpty()
    return "line $id (source ${line.source_id}): ${line.account} ${line.amount} ${line.asset} \"$description\""
}
