package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.dropCorrectedLine
import com.moneymanager.domain.model.AccountRecord
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.EventTime
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.LineFigure
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.TypedLine
import com.moneymanager.importengineapi.TypedRecord
import com.moneymanager.importengineapi.TypedTotal
import com.moneymanager.observationmatcher.Record
import com.moneymanager.observationmatcher.UNIDENTIFIED
import com.moneymanager.observationmatcher.requireFitsLedger
import com.moneymanager.observationmatcher.toLedgerUnits
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json

internal class SavedTyped(
    val key: SourceKey,
    val record: Long,
)

private val contentJson = Json

/** Adds or changes a typed record inside a request. One that says what it said before is left alone. */
internal suspend fun LedgerDatabase.saveTypedRecord(
    typed: TypedRecord,
    at: ChangeStamp,
): SavedTyped {
    requireValid(typed)
    val key = typed.key ?: return addTypedRecord(typed, newChange(at), at)
    val source = requireNotNull(read.sourceLifecycleQueries.typedSource(key.value).awaitAsOneOrNull()) { "There is no such typed record" }
    require(!read.sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()) { "Restore the record before changing it" }
    require(read.sourceLifecycleQueries.hasTypedContent(source).awaitAsOne()) { "This record can't be changed" }
    val previous = storedRecords(source, key).single()
    if (typedContent(source, Long.MAX_VALUE) == typed.copy(key = null)) return SavedTyped(key, previous.id)
    val change = newChange(at)
    preserveShown(listOf(previous.id), change)
    linkChange(change, source, SourceAction.READ_AGAIN)
    write.ledgerQueries.updateSourceTime(at.time.toString(), source)
    writeTypedRecord(source, previous.id, typed, change, at, previous)
    settle(change, listOf(previous.id))
    return SavedTyped(key, previous.id)
}

private suspend fun LedgerDatabase.addTypedRecord(
    typed: TypedRecord,
    change: Long,
    at: ChangeStamp,
): SavedTyped {
    val source = newTypedSource(change, at)
    val record = insertTypedRecord(source, typed, change, at)
    settle(change, listOf(record))
    return SavedTyped(SourceKey(read.sourceLifecycleQueries.sourceKey(source).awaitAsOne()), record)
}

/**
 * The fee that makes up what was sent and didn't arrive: a typed record of the account that paid, to its fee account. It
 * is said to be the same event as what was sent.
 */
fun feeRecord(
    date: LocalDate,
    account: Long,
    asset: Long,
    fee: BigDecimal,
): TypedRecord =
    TypedRecord(
        EventTime.DateOnly(date),
        "",
        listOf(
            TypedLine(AnswerAccount.Known(account), asset, -fee),
            TypedLine(AnswerAccount.Fees(account), asset, fee, feeOf = 0),
        ),
    )

/** A new record of the typed [source]. */
internal suspend fun LedgerDatabase.insertTypedRecord(
    source: Long,
    typed: TypedRecord,
    change: Long,
    at: ChangeStamp,
): Long {
    write.ledgerQueries.insertRecord(source, typed.date().toString(), typed.description)
    val record = read.ledgerQueries.lastId().awaitAsOne()
    writeTypedRecord(source, record, typed, change, at, previous = null)
    return record
}

/** What the record said before [change], as it was asked for. */
internal suspend fun LedgerDatabase.typedContent(
    source: Long,
    change: Long,
): TypedRecord? =
    read.sourceLifecycleQueries
        .typedContentBefore(source, change)
        .awaitAsOneOrNull()
        ?.let { contentJson.decodeFromString<TypedRecord>(it) }

private suspend fun LedgerDatabase.requireValid(typed: TypedRecord) {
    require(typed.lines.isNotEmpty() || typed.totals.isNotEmpty()) { "A record needs an amount" }
    require(typed.attributes.keys.none { it.isBlank() }) { "A detail needs a name" }
    require(typed.identifiers.all { it.type.isNotBlank() && it.value.isNotBlank() }) { "Invalid transaction identifier" }
    typed.payPeriod?.let(::requireOrdered)
    for (total in typed.totals) requireValid(total)
    for ([index, line] in typed.lines.withIndex()) {
        require(line.amount.compareTo(BigDecimal.ZERO) != 0) { "An amount can't be zero" }
        requireFitsLedger(line.amount)
        requireKind(line.asset, EntityKind.ASSET)
        requireKnown(line.account)
        line.figures.forEach(::requireNamed)
        line.feeOf?.let {
            require(it != index && it in typed.lines.indices && typed.lines[it].feeOf == null) { "A fee is of another amount" }
        }
        for (part in line.parts) {
            require(part.description.isNotBlank()) { "A part needs a description" }
            requireFitsLedger(part.amount)
            part.figures.forEach(::requireNamed)
            require(part.figures.none { it in line.figures }) { "A line and its part count towards one figure" }
        }
    }
    if (typed.onlyItemises) {
        require(typed.lines.all { it.parts.isNotEmpty() && !it.exchanged && it.feeOf == null }) {
            "What an amount was made of needs its parts and nothing else"
        }
    }
}

private suspend fun LedgerDatabase.requireValid(total: TypedTotal) {
    requireFitsLedger(total.amount)
    requireKind(total.asset, EntityKind.ASSET)
    requireKnown(total.account)
    requireNamed(total.figure)
    require(total.from <= total.through) { "A total's period ends before it starts" }
}

private fun requireNamed(figure: LineFigure) =
    require(figure.subject.isNotBlank() && figure.figure.isNotBlank()) { "A figure needs a subject and a name" }

private suspend fun LedgerDatabase.requireKnown(account: AnswerAccount) {
    when (account) {
        is AnswerAccount.Known -> requireKind(account.account, EntityKind.ACCOUNT)
        is AnswerAccount.Fees -> requireKind(account.account, EntityKind.ACCOUNT)
        is AnswerAccount.New -> require(account.name.isNotBlank()) { "A new account needs a name" }
        is AnswerAccount.NewFees -> require(account.name.isNotBlank()) { "A new account needs a name" }
        AnswerAccount.Unknown -> Unit
    }
}

private fun TypedRecord.date(): LocalDate =
    when (val at = time) {
        is EventTime.DateOnly -> at.date
        is EventTime.Exact -> at.instant.toLocalDateTime(TimeZone.UTC).date
    }

private class TypedAccount(
    val text: String,
    /** Null for one that is named only, or not at all. */
    val id: Long?,
    val asset: String,
    val answer: AnswerAccount,
    val assetId: Long,
)

private suspend fun LedgerDatabase.typedAccount(
    answer: AnswerAccount,
    asset: Long,
    change: Long,
    at: ChangeStamp,
): TypedAccount {
    val id =
        when (answer) {
            is AnswerAccount.Known -> answer.account
            is AnswerAccount.Fees -> feeAccountOf(answer.account, change)
            is AnswerAccount.NewFees -> feeAccountOf(namedAccount(answer.name, change, at), change)
            is AnswerAccount.New, AnswerAccount.Unknown -> null
        }
    val text =
        when {
            id != null -> read.entitiesQueries.entityName(id).awaitAsOne()
            answer is AnswerAccount.New -> answer.name.trim()
            else -> UNIDENTIFIED
        }
    return TypedAccount(text, id, read.assetsQueries.assetSymbol(asset).awaitAsOne(), answer, asset)
}

/** Says which account and asset a typed line is about. */
private suspend fun LedgerDatabase.linkTypedLine(
    source: Long,
    line: Long,
    account: TypedAccount,
    writer: ReportedEntityWriter,
) {
    write.assetsQueries.saveLineAssetRecord(line, typedRecord(source, account.assetId, EntityKind.ASSET))
    if (account.id != null) {
        write.entitiesQueries.saveLineAccountRecord(line, typedRecord(source, account.id, EntityKind.ACCOUNT))
    } else if (account.answer is AnswerAccount.New) {
        writer.storeAccount(AccountRecord(listOf(Fact(account.text)), emptyList()))?.let {
            write.entitiesQueries.saveLineAccountRecord(line, it)
        }
    }
}

private fun TypedTotal.period(): Pair<Long, Long> =
    from.atStartOfDayIn(TimeZone.UTC).epochSeconds to through.atStartOfDayIn(TimeZone.UTC).epochSeconds

/**
 * Writes all that [typed] says into [record]. A line of [previous] that has the same account and asset as one of the new
 * ones keeps its id, so that what was decided about it stays; any other is dropped as a new reading of a file drops one.
 */
private suspend fun LedgerDatabase.writeTypedRecord(
    source: Long,
    record: Long,
    typed: TypedRecord,
    change: Long,
    at: ChangeStamp,
    previous: Record?,
) {
    val ledgerReads = read.ledgerQueries
    val ledgerWrites = write.ledgerQueries
    val entitiesReads = read.entitiesQueries
    val entitiesWrites = write.entitiesQueries
    val accounts = typed.lines.map { typedAccount(it.account, it.asset, change, at) }
    val totalAccounts = typed.totals.map { typedAccount(it.account, it.asset, change, at) }
    val oldEntities = entitiesReads.sourceEntityRecords(source).awaitAsList()
    val kept = keptLines(previous, accounts)
    val keptTotals = keptTotals(previous, typed.totals, totalAccounts)
    if (previous != null) {
        ledgerWrites.parkLines(record)
        for (line in previous.lines + previous.stated) {
            if (line.id !in kept.values && line.id !in keptTotals.values) {
                dropCorrectedLine(line.id, change, recordContext(previous))
                continue
            }
            entitiesWrites.clearLineAccountReport(line.id)
            entitiesWrites.clearLineAccount(line.id)
            entitiesWrites.clearLineThrough(line.id)
            write.assetsQueries.clearLineAssetReport(line.id)
            write.assetsQueries.clearLineAsset(line.id)
            ledgerWrites.clearLineExchanged(line.id)
            ledgerWrites.clearLineFee(line.id)
            write.attributesQueries.clearLineSubLines(line.id)
            write.attributesQueries.clearLineFigure(line.id)
            write.reconciliationQueries.clearStatedTotal(line.id)
        }
        ledgerWrites.updateRecord(typed.date().toString(), typed.description, record)
        ledgerWrites.clearRecordAttributes(record)
        ledgerWrites.clearRecordInstant(record)
        ledgerWrites.clearOnlyItemises(record)
        ledgerWrites.clearRecordIdentifiers(record)
        ledgerWrites.clearPayPeriod(record)
    }
    if (typed.onlyItemises) ledgerWrites.saveOnlyItemises(record)
    for (identifier in typed.identifiers) {
        write.matchingEvidenceQueries.insertIdentifierType(identifier.type)
        write.matchingEvidenceQueries.saveIdentifier(record, identifier.value, identifier.type)
    }
    typed.payPeriod?.let {
        ledgerWrites.savePayPeriod(record, it.firstDate.toString(), it.lastDate.toString(), it.yearStart.toString())
    }
    (typed.time as? EventTime.Exact)?.let { write.matchingEvidenceQueries.saveInstant(record, it.instant.toString()) }
    for ([name, value] in typed.attributes) {
        write.attributesQueries.insertAttributeName(name.trim())
        write.attributesQueries.saveRecordAttribute(record, read.attributesQueries.attributeNameId(name.trim()).awaitAsOne(), value)
    }
    val writer = ReportedEntityWriter(this, source)
    val lineIds =
        typed.lines.mapIndexed { position, line ->
            val account = accounts[position]
            val old = kept[position]
            val lineId =
                if (old == null) {
                    ledgerWrites
                        .insertLine(record, source, position.toLong(), "CLAIMED", account.text, account.asset, line.amount.toString())
                    ledgerReads.lastId().awaitAsOne()
                } else {
                    ledgerWrites.updateLine(position.toLong(), "CLAIMED", account.text, account.asset, line.amount.toString(), old)
                    old
                }
            if (line.exchanged) ledgerWrites.markLineExchanged(lineId)
            linkTypedLine(source, lineId, account, writer)
            write.attributesQueries.saveLineFigures(lineId, line.figures)
            for ([index, part] in line.parts.withIndex()) {
                write.attributesQueries.saveSubLine(lineId, index.toLong(), part.description.trim(), part.amount.toLedgerUnits())
                write.attributesQueries.saveSubLineFigures(ledgerReads.lastId().awaitAsOne(), part.figures)
            }
            lineId
        }
    typed.totals.forEachIndexed { index, total ->
        val position = (typed.lines.size + index).toLong()
        val account = totalAccounts[index]
        val old = keptTotals[index]
        val lineId =
            if (old == null) {
                ledgerWrites.insertLine(record, source, position, "STATED", account.text, account.asset, total.amount.toString())
                ledgerReads.lastId().awaitAsOne()
            } else {
                ledgerWrites.updateLine(position, "STATED", account.text, account.asset, total.amount.toString(), old)
                old
            }
        val [from, to] = total.period()
        write.reconciliationQueries.saveStatedTotal(lineId, total.figure.subject.trim(), total.figure.figure.trim(), from, to)
        linkTypedLine(source, lineId, account, writer)
    }
    for ([position, line] in typed.lines.withIndex()) {
        line.feeOf?.let { ledgerWrites.saveLineFee(lineIds[position], lineIds[it]) }
    }
    refreshAccountRecognition(change)
    refreshAssetRecognition(change)
    if (previous != null && oldEntities.isNotEmpty()) {
        for (entity in oldEntities) entitiesWrites.removeEntityRecord(entity)
        refreshAccountRecognition(change)
        refreshAssetRecognition(change)
    }
    write.sourceLifecycleQueries.saveTypedContent(source, change, contentJson.encodeToString(typed.copy(key = null)))
}

/** The line of [previous] that each new line takes the place of, by the new line's position: only one that is clearly it. */
private fun keptLines(
    previous: Record?,
    lines: List<TypedAccount>,
): Map<Int, Long> {
    if (previous == null) return emptyMap()
    val old = previous.lines.groupBy { it.movement.account to it.movement.asset }
    return lines
        .withIndex()
        .groupBy { it.value.text to it.value.asset }
        .mapNotNull { [key, new] ->
            val line = old[key]?.singleOrNull()
            if (line != null && new.size == 1) new.single().index to line.id else null
        }.toMap()
}

/** As [keptLines], for the totals: one of the same account, asset, figure and period is the same one. */
private suspend fun LedgerDatabase.keptTotals(
    previous: Record?,
    totals: List<TypedTotal>,
    accounts: List<TypedAccount>,
): Map<Int, Long> {
    if (previous == null) return emptyMap()
    val stored =
        read.reconciliationQueries
            .recordStatedTotals(previous.id)
            .awaitAsList()
            .associateBy { it.record_line_id }
    val old =
        previous.stated
            .mapNotNull { line ->
                stored[line.id]?.let {
                    listOf(line.movement.account, line.movement.asset, it.subject, it.figure, it.from_timestamp, it.to_timestamp) to line.id
                }
            }.toMap()
    return totals
        .withIndex()
        .mapNotNull { [index, total] ->
            val [from, to] = total.period()
            val account = accounts[index]
            val key = listOf(account.text, account.asset, total.figure.subject.trim(), total.figure.figure.trim(), from, to)
            old[key]?.let { index to it }
        }.toMap()
}

/** The same decision with the ids of the records that the request's typed records made. */
internal fun RequestDecision.about(saved: List<SavedTyped>): RequestDecision {
    fun id(record: Long): Long =
        if (record >= 0) record else requireNotNull(saved.getOrNull((-1L - record).toInt())) { "No such typed record" }.record

    return when (this) {
        is RequestDecision.SetAttribute -> copy(records = records.map(::id))

        is RequestDecision.RemoveAttribute -> copy(records = records.map(::id))

        is RequestDecision.Categorise -> copy(records = records.map(::id))

        is RequestDecision.Happened -> copy(record = id(record))

        is RequestDecision.CorrectDate -> copy(record = id(record))

        is RequestDecision.CorrectDescription -> copy(record = id(record))

        is RequestDecision.Believe -> copy(record = id(record))

        is RequestDecision.SameEvent -> copy(record = id(record), other = id(other))

        is RequestDecision.Void -> copy(record = id(record))

        is RequestDecision.Refund -> copy(refund = id(refund), purchase = id(purchase))

        is RequestDecision.AnswerGap -> copy(record = id(record))

        is RequestDecision.NothingMissing -> copy(record = id(record))

        is RequestDecision.NoPayslip -> copy(record = id(record))

        is RequestDecision.Adopt -> copy(record = id(record))

        is RequestDecision.DifferenceUnknown -> copy(record = id(record))

        is RequestDecision.Reapply -> copy(record = id(record), other = other?.let(::id))

        is RequestDecision.CorrectAmounts,
        is RequestDecision.CorrectAccount,
        is RequestDecision.CorrectAsset,
        is RequestDecision.Exchanged,
        is RequestDecision.Withdraw,
        is RequestDecision.LinkComparisonAccount,
        is RequestDecision.NoComparisonAccount,
        is RequestDecision.TypeWorth,
        is RequestDecision.LoseAgain,
        is RequestDecision.CloseQuestion,
        is RequestDecision.DecideAgain,
        -> this
    }
}
