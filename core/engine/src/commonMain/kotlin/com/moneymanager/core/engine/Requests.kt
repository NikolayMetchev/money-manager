package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.SourceKey
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** A change to a person's entities, saved with the rest of a request. */
sealed interface Edit {
    /** An entity with all that is known of it: nothing else in the request could name what this makes. */
    data class Create(
        val kind: EntityKind,
        val name: String,
        val facts: List<TypedFact> = emptyList(),
        val settings: List<Setting> = emptyList(),
    ) : Edit

    /** Sets or clears what an entity has only one of. */
    data class Set(
        val entity: Long,
        val setting: Setting,
    ) : Edit

    data class AddFacts(
        val entity: Long,
        val facts: List<TypedFact>,
    ) : Edit

    data class RemoveFact(
        val entity: Long,
        val fact: TypedFact,
    ) : Edit

    data class Rename(
        val entity: Long,
        val name: String,
    ) : Edit

    data class Pattern(
        val entity: Long,
        val pattern: String,
    ) : Edit

    data class InstitutionName(
        val entity: Long,
        val institution: String,
        val name: String,
    ) : Edit

    data class Merge(
        val entity: Long,
        val into: Long,
    ) : Edit

    data class NotSame(
        val first: Long,
        val second: Long,
    ) : Edit

    data class Delete(
        val entity: Long,
    ) : Edit
}

/** A decision about records, saved with the rest of a request. */
sealed interface RequestDecision {
    data class CorrectAmounts(
        val amounts: Map<Long, BigDecimal>,
    ) : RequestDecision

    data class CorrectDate(
        val record: Long,
        val date: LocalDate,
    ) : RequestDecision

    data class CorrectDescription(
        val record: Long,
        val description: String,
    ) : RequestDecision

    data class Believe(
        val record: Long,
        val fact: ChosenFact,
    ) : RequestDecision

    data class SameEvent(
        val record: Long,
        val other: Long,
        val same: Boolean,
    ) : RequestDecision

    data class Void(
        val record: Long,
        val reason: String,
    ) : RequestDecision

    data class Withdraw(
        val decision: Long,
    ) : RequestDecision

    /** The event of [refund] refunds (or doesn't) the event of [purchase]. */
    data class Refund(
        val refund: Long,
        val purchase: Long,
        val refunds: Boolean = true,
    ) : RequestDecision

    /** Answers the [gap] of [record] with lines a person typed, or a suggestion's. */
    data class AnswerGap(
        val record: Long,
        val gap: String,
        val lines: List<AnswerLine>,
    ) : RequestDecision

    /** Nothing is missing from the [gap] of [record]. */
    data class NothingMissing(
        val record: Long,
        val gap: String,
    ) : RequestDecision

    /** The comparison's account [name] is our [account]. */
    data class LinkComparisonAccount(
        val comparison: String,
        val name: String,
        val account: Long,
    ) : RequestDecision

    /** The comparison's account [name] is none of ours. */
    data class NoComparisonAccount(
        val comparison: String,
        val name: String,
    ) : RequestDecision

    /** We lack this event of a comparison, so it counts. */
    data class Adopt(
        val record: Long,
    ) : RequestDecision

    /** The adopted [line] is about our [account]. */
    data class ChooseAccount(
        val line: Long,
        val account: Long,
    ) : RequestDecision

    /** Our [account] is worth [amount] of [asset] at [worthAt]: a house, say, which no source values. */
    data class TypeWorth(
        val account: Long,
        val asset: Long,
        val amount: BigDecimal,
        val worthAt: Instant,
    ) : RequestDecision
}

/**
 * Previews a request: the same work as [applyRequest], rolled back, so the report is exactly what confirming saves. Nothing
 * is held while a person looks at it, except the database's mark.
 */
suspend fun MoneyManagerDatabase.previewRequest(request: ImportRequest): ImportPreview {
    val prepared =
        request.copy(
            files = checkBatches(request).map { it.copied() },
            downloads = checkDownloads(request).map { it.copied() },
            folderLinks = request.folderLinks.toList(),
            keepReplacedSources = request.keepReplacedSources.toSet(),
        )
    val identities = prepared.files.associateWith { it.readingIdentity() }
    return withContext(RequestChange()) {
        this@previewRequest.transactionWithResult {
            val mark = this@previewRequest.mark()
            val report = this@previewRequest.run(prepared, identities, RequestStatus.READY)
            rollback(ImportPreview(report, mark, this@previewRequest, prepared, identities))
        }
    }
}

/** Plans and saves a request in one call, as one change. A request with any part refused saves nothing. */
suspend fun MoneyManagerDatabase.applyRequest(request: ImportRequest): ImportReport {
    val checked =
        try {
            request.copy(files = checkBatches(request), downloads = checkDownloads(request))
        } catch (refused: IllegalArgumentException) {
            return refusedReport(refused)
        }
    val identities = checked.files.associateWith { it.readingIdentity() }
    return this.saved(checked, identities)
}

class ImportPreview internal constructor(
    val report: ImportReport,
    private val mark: String,
    private val database: MoneyManagerDatabase,
    private val request: ImportRequest,
    private val identities: Map<FileBatch, ReadingIdentity>,
) {
    /**
     * Saves exactly what was previewed. If anything was saved since, nothing is, and the report asks for a fresh preview. A
     * preview that was refused stays refused.
     */
    suspend fun confirm(): ImportReport =
        when {
            report.status != RequestStatus.READY -> report
            else -> database.saved(request, identities, mark)
        }
}

private suspend fun MoneyManagerDatabase.saved(
    request: ImportRequest,
    identities: Map<FileBatch, ReadingIdentity>,
    expectedMark: String? = null,
): ImportReport =
    // Outside the transaction, so it runs on the caller's thread throughout.
    withContext(RequestChange()) {
        this@saved.transactionWithResult {
            if (expectedMark != null && this@saved.mark() != expectedMark) return@transactionWithResult staleReport()
            val report = this@saved.run(request, identities, RequestStatus.SAVED)
            if (report.status == RequestStatus.REFUSED) rollback(report) else report
        }
    }

/** Does the whole request inside the caller's transaction, and reports the difference it made. */
private suspend fun MoneyManagerDatabase.run(
    request: ImportRequest,
    identities: Map<FileBatch, ReadingIdentity>,
    status: RequestStatus,
): ImportReport {
    val before = this.snapshot()
    try {
        require(
            (
                request.files.map {
                    it.batch
                } + request.downloads.map { it.batch }
            ).none { it.source in request.sourceChanges },
        ) { "Conflicting actions for one source" }
        // Before a source goes, so that its decisions aren't kept for another record just to be missed here.
        val [withdrawn, decided] = request.decisions.partition { it is RequestDecision.Withdraw }
        for (decision in withdrawn) this.decide(decision, request.time)
        this.applyImport(request.files, request.time, identities, request.downloads)
        this.applyFolderLinks(request.folderLinks, request.keepReplacedSources, request.time)
        // What comes back is matched before anything goes, so a transaction that one source leaves to another stays the same one.
        val [restored, removed] = request.sourceChanges.entries.partition { it.value == SourceChange.RESTORE }
        for ([source, change] in restored) this.change(source, change, request.time)
        if (restored.isNotEmpty() && removed.isNotEmpty()) this.settleWaiting()
        for ([source, change] in removed) this.change(source, change, request.time)
        for (edit in request.edits) this.edit(edit, request.time)
        for (decision in decided) this.decide(decision, request.time)
        this.finishRequest()
    } catch (refused: IllegalArgumentException) {
        return refusedReport(refused)
    }
    return this.report(status, before, this.snapshot(), request)
}

private suspend fun MoneyManagerDatabase.change(
    source: SourceKey,
    change: SourceChange,
    at: ChangeStamp,
) = require(this.changeFileSource(source, change, at)) { "Nothing to ${change.name.lowercase()} for ${source.value}" }

private suspend fun MoneyManagerDatabase.edit(
    edit: Edit,
    at: ChangeStamp,
) {
    when (edit) {
        is Edit.Create -> {
            this.createEntity(edit.kind, edit.name, at, edit.facts, edit.settings)
        }

        is Edit.Set -> {
            this.changeSetting(edit.entity, edit.setting, at)
        }

        is Edit.AddFacts -> {
            this.addEntityFacts(edit.entity, edit.facts, at)
        }

        is Edit.RemoveFact -> {
            this.removeEntityFact(edit.entity, edit.fact, at)
        }

        is Edit.Rename -> {
            this.renameEntity(edit.entity, edit.name, at)
        }

        is Edit.Pattern -> {
            this.setEntityPattern(edit.entity, edit.pattern, at)
        }

        is Edit.InstitutionName -> {
            this.setInstitutionName(edit.entity, edit.institution, edit.name, at)
        }

        is Edit.Merge -> {
            val outcome = this.mergeEntity(edit.entity, edit.into, at)
            if (outcome is MergeOutcome.Refused) throw MergeRefused(outcome.transactions)
        }

        is Edit.NotSame -> {
            this.refuseSameEntity(edit.first, edit.second, at)
        }

        is Edit.Delete -> {
            this.deleteEntity(edit.entity, at)
        }
    }
}

private suspend fun MoneyManagerDatabase.decide(
    decision: RequestDecision,
    at: ChangeStamp,
) {
    when (decision) {
        is RequestDecision.CorrectAmounts -> this.correctAmounts(decision.amounts, at)
        is RequestDecision.CorrectDate -> this.correctDate(decision.record, decision.date, at)
        is RequestDecision.CorrectDescription -> this.correctDescription(decision.record, decision.description, at)
        is RequestDecision.Believe -> this.believe(decision.record, decision.fact, at)
        is RequestDecision.SameEvent -> this.decideSameEvent(decision.record, decision.other, decision.same, at)
        is RequestDecision.Void -> this.voidRecord(decision.record, decision.reason, at)
        is RequestDecision.Withdraw -> this.withdrawDecision(decision.decision, at)
        is RequestDecision.Refund -> this.decideRefund(decision.refund, decision.purchase, decision.refunds, at)
        is RequestDecision.AnswerGap -> this.answerGap(decision.record, decision.gap, decision.lines, at)
        is RequestDecision.NothingMissing -> this.nothingMissing(decision.record, decision.gap, at)
        is RequestDecision.LinkComparisonAccount -> this.linkComparisonAccount(decision.comparison, decision.name, decision.account, at)
        is RequestDecision.NoComparisonAccount -> this.rejectComparisonAccount(decision.comparison, decision.name, at)
        is RequestDecision.Adopt -> this.adopt(decision.record, at)
        is RequestDecision.ChooseAccount -> this.chooseAdoptedAccount(decision.line, decision.account, at)
        is RequestDecision.TypeWorth -> this.typeWorth(decision.account, decision.asset, decision.amount, decision.worthAt, at)
    }
}

private fun FileBatch.copied(): FileBatch =
    FileBatch(
        fileName,
        rows.mapValues { [_, values] -> values.toList() },
        batch.copy(unread = batch.unread.toList()),
        original.copyOf(),
        sheets.mapValues { [_, content] -> content.copy(columns = content.columns.toList()) },
        pdf?.let { pdf -> pdf.copy(pages = pdf.pages.map { it.copy(lines = it.lines.toList()) }, cellOrigins = pdf.cellOrigins.toMap()) },
        databaseRows.mapValues { [_, origins] -> origins.toSet() },
        catalogueName,
    )

private fun DownloadBatch.copied(): DownloadBatch =
    copy(
        batch = batch.copy(unread = batch.unread.toList()),
        exchanges = exchanges.map { it.copy(headers = it.headers.toMap()) },
        coverage = coverage.toMap(),
        items = items.toMap(),
    )
