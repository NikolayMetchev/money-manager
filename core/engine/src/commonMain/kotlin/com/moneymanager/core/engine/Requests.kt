package com.moneymanager.core.engine

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.SourceKey
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** A set, under a name that [Edit.Set] doesn't hide. */
typealias DaysOrDates<T> = Set<T>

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

/** Which of an asset's codes it is shown by after an amount. */
    data class ShowAs(
        val entity: Long,
        val type: String,
        val value: String,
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

    data class CreateCategory(
        val name: String,
        val parent: Long? = null,
    ) : Edit

    /** Renames or moves a category. */
    data class ChangeCategory(
        val category: Long,
        val name: String,
        val parent: Long?,
    ) : Edit

    /** The payments given the category are given [replacement], or none. */
    data class RemoveCategory(
        val category: Long,
        val replacement: Long?,
    ) : Edit

    /** Adds a location, or gives the one of this name these days. */
    data class SaveLocation(
        val name: String,
        val zone: TimeZone,
        val holidays: DaysOrDates<LocalDate>,
        val weekend: DaysOrDates<DayOfWeek>,
    ) : Edit

    /** Refused while an account is at the location, or it is the default one. */
    data class RemoveLocation(
        val location: Long,
    ) : Edit

    /** Where an account is that has no location of its own. */
    data class DefaultLocation(
        val location: Long,
    ) : Edit

    /** The currency that comes first in lists of assets and is offered in forms. */
    data class DefaultCurrency(
        val asset: Long,
    ) : Edit

    /** Brings a removed category back. What its payments became stays, unless those decisions are withdrawn too. */
    data class RestoreCategory(
        val category: Long,
    ) : Edit
}

/** The category that payments are given. */
sealed interface CategoryChoice {
    data class Existing(
        val category: Long,
    ) : CategoryChoice

    /**
     * One that a person typed, which is part of [parent] or at the top. It is made with the save. One of the same name in the
     * same place is that one, so two groups of a request make one category.
     */
    data class Named(
        val name: String,
        val parent: Long? = null,
    ) : CategoryChoice
}

/** A decision about records, saved with the rest of a request. */
sealed interface RequestDecision {
    data class CorrectAmounts(
        val amounts: Map<Long, BigDecimal>,
    ) : RequestDecision

/** A line is really about another account, which may be one that is named for the first time. */
    data class CorrectAccount(
        val line: Long,
        val account: AnswerAccount,
    ) : RequestDecision

    data class CorrectAsset(
        val line: Long,
        val asset: Long,
    ) : RequestDecision

    data class SetAttribute(
        val records: List<Long>,
        val name: String,
        val value: String,
    ) : RequestDecision

    data class RemoveAttribute(
        val records: List<Long>,
        val name: String,
    ) : RequestDecision

    /** Gives the category, or with null none. */
    data class Categorise(
        val records: List<Long>,
        val category: CategoryChoice?,
    ) : RequestDecision {
        constructor(records: List<Long>, category: Long?) : this(records, category?.let(CategoryChoice::Existing))
    }

    /** The event did happen, though its source says declined. */
    data class Happened(
        val record: Long,
    ) : RequestDecision

    data class CorrectDate(
        val record: Long,
        val time: EventTime,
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

    /** Nobody knows what the difference between the amounts of the event of [record] was. */
    data class DifferenceUnknown(
        val record: Long,
    ) : RequestDecision

    /**
     * Makes a decision that lost its target again, about [record], and withdraws the old one. A decision about an amount or
     * an account takes the [line] of the record that it is about, else the one like the line it was about. One about two
     * records takes the [other], else the one it was about, if that is still there.
     */
    data class Reapply(
        val decision: Long,
        val record: Long,
        val line: Long? = null,
        val other: Long? = null,
    ) : RequestDecision

    /** A decision that was forgotten or made again lost its target, and waits for a person as it did. Only an undo asks it. */
    data class LoseAgain(
        val content: String,
    ) : RequestDecision

    /** Decides again what a withdrawn decision decided, as a new decision. */
    data class DecideAgain(
        val decision: Long,
    ) : RequestDecision

    /** Leaves a question as it is: nothing is wrong. */
    data class CloseQuestion(
        val question: QuestionRef,
    ) : RequestDecision

    /** The event of [refund] refunds (or doesn't) the event of [purchase]. */
    data class Refund(
        val refund: Long,
        val purchase: Long,
        val refunds: Boolean = true,
    ) : RequestDecision

    /** There was no payslip for the days [from] to [through], after the payslip of [record]: unpaid leave, say. */
    data class NoPayslip(
        val record: Long,
        val from: LocalDate,
        val through: LocalDate,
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

    /** The comparison's account [name] is our [account], which may be one that is named for the first time. */
    data class LinkComparisonAccount(
        val comparison: String,
        val name: String,
        val account: AnswerAccount,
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

    /** The line is one side of an exchange: what is exchanged needn't add up. It is said of both sides. */
    data class Exchanged(
        val line: Long,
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
    val prepared = prepared(request)
    val identities = prepared.identities()
    return withContext(RequestChange()) {
        this@previewRequest.transactionWithResult {
            val mark = this@previewRequest.mark()
            val report = this@previewRequest.run(prepared, identities, RequestStatus.READY)
            rollback(ImportPreview(report) { this@previewRequest.saved(prepared, identities, mark) })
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
suspend fun MoneyManagerDatabase.applyUnlessMore(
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
suspend fun MoneyManagerDatabase.applyRequest(request: ImportRequest): ImportReport {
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

private suspend fun MoneyManagerDatabase.saved(
    request: ImportRequest,
    identities: Identities,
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
    identities: Identities,
    status: RequestStatus,
): ImportReport {
    val matching = this.canChangeMatches(request)
    // Balances are only checked for the accounts of sources, and a request of edits alone has none.
    val checked = request.files.isNotEmpty() || request.downloads.isNotEmpty() || request.sourceChanges.isNotEmpty()
    val typed = request.typed.isNotEmpty()
    val before = if (matching) this.snapshot(withChecks = checked, withTyped = typed) else null
    val mark = before?.mark ?: this.mark()
    if (matching) requestChange()?.baseline = this.baseline()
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
        // What the sources brought may have changed which events of a comparison count.
        requestChange()?.forgetComparisons()
        for (decision in decided) this.decide(decision.about(saved), request.time)
        for (edit in removals) this.edit(edit, request.time)
        this.finishRequest()
    } catch (refused: IllegalArgumentException) {
        return refusedReport(refused)
    }
    // What only shows differently is not worth reading the whole ledger for.
    if (before == null) return ImportReport(status, changed = this.mark() != mark)
    return this
        .report(status, before, this.snapshot(withChecks = checked, withTyped = typed), request)
        .copy(typedSources = saved.map { it.key })
}

private suspend fun MoneyManagerDatabase.canChangeMatches(request: ImportRequest): Boolean =
    request.files.isNotEmpty() || request.downloads.isNotEmpty() || request.sourceChanges.isNotEmpty() ||
        request.folderLinks.isNotEmpty() || request.edits.isNotEmpty() || request.typed.isNotEmpty() ||
        request.decisions.any { this.canChangeMatches(it) }

internal suspend fun MoneyManagerDatabase.canChangeMatches(decision: RequestDecision): Boolean =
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

private suspend fun MoneyManagerDatabase.decide(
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
