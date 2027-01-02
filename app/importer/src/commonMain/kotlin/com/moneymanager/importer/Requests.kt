package com.moneymanager.importer

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.DownloadBatch
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.FileBatch
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importengineapi.SourceChange
import com.moneymanager.importengineapi.staleReport
import com.moneymanager.tasks.step
import kotlinx.coroutines.withContext

/**
 * Previews a request: the same work as [applyRequest], rolled back, so the report is exactly what confirming saves. Nothing
 * is held while a person looks at it, except the database's mark. [keep] writes accompanying metadata in both
 * transactions, so it can be replayed with the request.
 */
suspend fun LedgerDatabase.previewRequest(
    request: ImportRequest,
    keep: suspend () -> Unit = {},
): ImportPreview {
    val [prepared, identities] = step("Checking what was read") { prepared(request).let { it to it.identities() } }
    return withContext(RequestChange()) {
        this@previewRequest.transactionWithResult {
            val mark = this@previewRequest.mark()
            val report = this@previewRequest.run(prepared, identities, RequestStatus.READY)
            if (report.status == RequestStatus.READY) keep()
            rollback(ImportPreview(report) { this@previewRequest.saved(prepared, identities, mark, keep) })
        }
    }
}

private class Identities(
    val files: Map<FileBatch, ReadingIdentity>,
    val downloads: Map<SourceKey, String>,
)

/** Worked out before a transaction, as hashing may suspend. */
private suspend fun ImportRequest.identities(): Identities =
    Identities(files.associateWith { it.readingIdentity() }, downloads.associate { it.batch.source to it.readingIdentity() })

/** What is kept of a request until it is confirmed, so that nothing a caller still holds can change it. */
private fun prepared(request: ImportRequest): ImportRequest =
    request.copy(
        files = checkBatches(request).map { it.copied() },
        downloads = checkDownloads(request).map { it.copied() },
        folderLinks = request.folderLinks.toList(),
        typed = request.typed.map { record -> record.copy(lines = record.lines.map { it.copy(parts = it.parts.toList()) }) },
        keepReplacedSources = request.keepReplacedSources.toSet(),
    )

/**
 * Saves a request unless it changes more than a person knows about: it is saved if no transaction is made, changed or gone
 * but those of [known]. Otherwise nothing is saved, and the preview says what would be different and can be confirmed. The
 * work is done once either way. The report of one that was saved says so.
 */
suspend fun LedgerDatabase.applyUnlessMore(
    request: ImportRequest,
    known: Set<Long>,
): ImportPreview {
    val prepared =
        try {
            prepared(request)
        } catch (refused: IllegalArgumentException) {
            return ImportPreview.refused(refused)
        }
    val identities = prepared.identities()
    return withContext(RequestChange()) {
        this@applyUnlessMore.transactionWithResult {
            val mark = this@applyUnlessMore.mark()
            val report = this@applyUnlessMore.run(prepared, identities, RequestStatus.SAVED)
            val altered = report.transactionsMade + report.transactionsChanged + report.transactionsRemoved
            val saved = report.status == RequestStatus.SAVED && known.containsAll(altered)
            val shown = if (saved || report.status == RequestStatus.REFUSED) report else report.copy(status = RequestStatus.READY)
            val preview = ImportPreview(shown) { this@applyUnlessMore.saved(prepared, identities, mark) }
            if (saved) preview else rollback(preview)
        }
    }
}

/** Plans and saves a request in one call, as one change. A request with any part refused saves nothing. */
suspend fun LedgerDatabase.applyRequest(request: ImportRequest): ImportReport {
    val checked =
        try {
            request.copy(files = checkBatches(request), downloads = checkDownloads(request))
        } catch (refused: IllegalArgumentException) {
            return refusedReport(refused)
        }
    return this.saved(checked, checked.identities())
}

class ImportPreview internal constructor(
    val report: ImportReport,
    private val saving: (suspend () -> ImportReport)?,
) {
    companion object {
        /** The preview of a request that can't even be planned. It can't be confirmed. */
        fun refused(problem: IllegalArgumentException): ImportPreview = ImportPreview(refusedReport(problem), null)
    }

    /**
     * Saves exactly what was previewed. If anything was saved since, nothing is, and the report asks for a fresh preview. A
     * preview that was refused stays refused.
     */
    suspend fun confirm(): ImportReport = if (report.status == RequestStatus.READY) saving?.invoke() ?: report else report
}

private suspend fun LedgerDatabase.saved(
    request: ImportRequest,
    identities: Identities,
    expectedMark: String? = null,
    keep: suspend () -> Unit = {},
): ImportReport =
    // Outside the transaction, so it runs on the caller's thread throughout.
    withContext(RequestChange()) {
        this@saved.transactionWithResult {
            if (expectedMark != null && this@saved.mark() != expectedMark) return@transactionWithResult staleReport()
            val report = this@saved.run(request, identities, RequestStatus.SAVED)
            if (report.status == RequestStatus.REFUSED) rollback(report)
            keep()
            report
        }
    }

/** Does the whole request inside the caller's transaction, and reports the difference it made. */
private suspend fun LedgerDatabase.run(
    request: ImportRequest,
    identities: Identities,
    status: RequestStatus,
): ImportReport {
    this.logAboutTo(request)
    return this.applyChange(request, identities, status).also(::logOutcome)
}

private suspend fun LedgerDatabase.applyChange(
    request: ImportRequest,
    identities: Identities,
    status: RequestStatus,
): ImportReport {
    val matching = this.canChangeMatches(request)
    val basis = step("Noting how things are now") { this.reportBasis(request, matching) }
    requestChange()?.narrow = request.bringsNoImport
    requestChange()?.rewritten = basis.rewritten
    if (matching) requestChange()?.baseline = step("Reading what is already matched") { this.baseline() }
    var saved = emptyList<SavedTyped>()
    try {
        require(
            (
                request.files.map {
                    it.batch
                } + request.downloads.map { it.batch }
            ).none { it.source in request.sourceChanges },
        ) { "Conflicting actions for one source" }
        val changed = request.typed.mapNotNull { it.key }
        require(changed.distinct() == changed && changed.none { it in request.sourceChanges }) { "Conflicting actions for one source" }
        // Before a source goes, so that its decisions aren't kept for another record just to be missed here.
        val [withdrawn, decided] = request.decisions.partition { it is RequestDecision.Withdraw }
        for (decision in withdrawn) this.decide(decision, request.time)
        this.applyImport(request.files, request.time, identities.files, request.downloads, identities.downloads)
        this.applyFolderLinks(request.folderLinks, request.keepReplacedSources, request.time)
        // What comes back is matched before anything goes, so a transaction that one source leaves to another stays the same one.
        val [restored, removed] = request.sourceChanges.entries.partition { it.value == SourceChange.RESTORE }
        for ([source, change] in restored) this.change(source, change, request.time)
        if (restored.isNotEmpty() && removed.isNotEmpty()) this.settleWaiting()
        for ([source, change] in removed) this.change(source, change, request.time)
        requestChange()?.undoes = request.undoes
        // A category goes after the decisions, which may say what its payments become instead.
        val [removals, edits] = request.edits.partition { it is Edit.RemoveCategory }
        for (edit in edits) this.edit(edit, request.time)
        saved = request.typed.map { this.saveTypedRecord(it, request.time) }
        if (request.bringsNoImport && request.decisions.isEmpty() && request.edits.isEmpty()) {
            requestChange()?.typedRecords = saved.mapTo(mutableSetOf()) { it.record }
        }
        // What the sources brought may have changed which events of a comparison count.
        requestChange()?.forgetComparisons()
        for (decision in decided) this.decide(decision.about(saved), request.time)
        for (edit in removals) this.edit(edit, request.time)
        this.finishRequest()
    } catch (refused: IllegalArgumentException) {
        return refusedReport(refused)
    }
    // What only shows differently is not worth reading the whole ledger for.
    if (!matching) return ImportReport(status, changed = this.mark() != basis.mark)
    return step("Writing the report") { basis.report(this, status, request, saved.map { it.key }) }
        .copy(typedSources = saved.map { it.key })
}

private suspend fun LedgerDatabase.canChangeMatches(request: ImportRequest): Boolean =
    request.files.isNotEmpty() || request.downloads.isNotEmpty() || request.sourceChanges.isNotEmpty() ||
        request.folderLinks.isNotEmpty() || request.edits.isNotEmpty() || request.typed.isNotEmpty() ||
        request.decisions.any { this.canChangeMatches(it) }

internal suspend fun LedgerDatabase.canChangeMatches(decision: RequestDecision): Boolean =
    when (decision) {
        is RequestDecision.Categorise,
        is RequestDecision.SetAttribute,
        is RequestDecision.RemoveAttribute,
        is RequestDecision.Refund,
        is RequestDecision.LoseAgain,
        is RequestDecision.CloseQuestion,
        is RequestDecision.NoPayslip,
        -> {
            false
        }

        is RequestDecision.Withdraw -> {
            !this.decisionOnlyShows(decision.decision) && !this.decisionOnlyCompares(decision.decision)
        }

        is RequestDecision.Void -> {
            !this.voidOnlyCompares(decision.record)
        }

        is RequestDecision.SameEvent -> {
            !this.sameEventOnlyCompares(decision.record, decision.other)
        }

        is RequestDecision.LinkComparisonAccount -> {
            decision.account !is AnswerAccount.Known || !this.linkOnlyCompares(decision.comparison)
        }

        is RequestDecision.NoComparisonAccount -> {
            !this.linkOnlyCompares(decision.comparison)
        }

        is RequestDecision.DecideAgain -> {
            !this.decisionOnlyShows(decision.decision) && !this.decisionOnlyCompares(decision.decision)
        }

        else -> {
            true
        }
    }

private suspend fun LedgerDatabase.change(
    source: SourceKey,
    change: SourceChange,
    at: ChangeStamp,
) = require(this.changeFileSource(source, change, at)) { "Nothing to ${change.name.lowercase()} for ${source.value}" }

private suspend fun LedgerDatabase.edit(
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

        is Edit.ShowAs -> {
            this.chooseSymbol(edit.entity, edit.type, edit.value, at)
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

        is Edit.CreateCategory -> {
            this.createCategory(edit.name, edit.parent, at)
        }

        is Edit.ChangeCategory -> {
            this.editCategory(edit.category, edit.name, edit.parent, at)
        }

        is Edit.RemoveCategory -> {
            this.removeCategory(edit.category, edit.replacement, at)
        }

        is Edit.SaveLocation, is Edit.RemoveLocation, is Edit.DefaultLocation, is Edit.DefaultCurrency -> {
            this.placeEdit(edit, at)
        }

        is Edit.RestoreCategory -> {
            this.restoreCategory(edit.category, at)
        }
    }
}

private suspend fun LedgerDatabase.decide(
    decision: RequestDecision,
    at: ChangeStamp,
) {
    when (decision) {
        is RequestDecision.CorrectAmounts -> this.correctAmounts(decision.amounts, at)
        is RequestDecision.CorrectDate -> this.correctDate(decision.record, decision.time, at)
        is RequestDecision.CorrectDescription -> this.correctDescription(decision.record, decision.description, at)
        is RequestDecision.Believe -> this.believe(decision.record, decision.fact, at)
        is RequestDecision.SameEvent -> this.decideSameEvent(decision.record, decision.other, decision.same, at)
        is RequestDecision.Void -> this.voidRecord(decision.record, decision.reason, at)
        is RequestDecision.Withdraw -> this.withdrawDecision(decision.decision, at)
        is RequestDecision.DecideAgain -> this.decideAgain(decision.decision, at)
        is RequestDecision.DifferenceUnknown -> this.decideDifferenceUnknown(decision.record, at)
        is RequestDecision.Reapply -> this.reapplyDecision(decision, at)
        is RequestDecision.LoseAgain -> this.loseAgain(decision.content, at)
        is RequestDecision.CloseQuestion -> this.closeQuestion(decision.question, at)
        is RequestDecision.NoPayslip -> this.sayNoPayslip(decision.record, decision.from, decision.through, at)
        is RequestDecision.Refund -> this.decideRefund(decision.refund, decision.purchase, decision.refunds, at)
        is RequestDecision.AnswerGap -> this.answerGap(decision.record, decision.gap, decision.lines, at)
        is RequestDecision.NothingMissing -> this.nothingMissing(decision.record, decision.gap, at)
        is RequestDecision.LinkComparisonAccount -> this.linkComparisonAccount(decision.comparison, decision.name, decision.account, at)
        is RequestDecision.NoComparisonAccount -> this.rejectComparisonAccount(decision.comparison, decision.name, at)
        is RequestDecision.Adopt -> this.adopt(decision.record, at)
        is RequestDecision.CorrectAccount -> this.correctAccount(decision.line, decision.account, at)
        is RequestDecision.CorrectAsset -> this.correctAsset(decision.line, decision.asset, at)
        is RequestDecision.Exchanged -> this.markExchanged(decision.line, at)
        is RequestDecision.SetAttribute -> this.setAttribute(decision.records, decision.name, decision.value, at)
        is RequestDecision.RemoveAttribute -> this.removeAttribute(decision.records, decision.name, at)
        is RequestDecision.Categorise -> this.categoriseAs(decision.records, decision.category, at)
        is RequestDecision.Happened -> this.happened(decision.record, at)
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
        skipped.toMap(),
    )

private fun DownloadBatch.copied(): DownloadBatch =
    copy(
        batch = batch.copy(unread = batch.unread.toList()),
        exchanges = exchanges.map { it.copy(headers = it.headers.toMap()) },
        coverage = coverage.toMap(),
        items = items.toMap(),
        skipped = skipped.toMap(),
    )
