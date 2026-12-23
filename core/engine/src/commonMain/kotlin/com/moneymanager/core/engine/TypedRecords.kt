package com.moneymanager.core.engine

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.dropCorrectedLine
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.model.AccountRecord
import com.moneymanager.core.model.ChangeStamp
import com.moneymanager.core.model.EventTime
import com.moneymanager.core.model.Fact
import com.moneymanager.core.model.LedgerDecimalSerializer
import com.moneymanager.core.model.SourceKey
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Part of a typed amount, as an item on a receipt. */
@Serializable
data class TypedPart(
    val description: String,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
)

/** One amount of a typed record. It is a claim, as a person is no account's statement. */
@Serializable
data class TypedLine(
    val account: AnswerAccount,
    val asset: Long,
    @Serializable(with = LedgerDecimalSerializer::class)
    val amount: BigDecimal,
    /** One side of an exchange. */
    val exchanged: Boolean = false,
    /** The line of this record, by its place, that this one is a fee of. */
    val feeOf: Int? = null,
    /** What the amount was made of. */
    val parts: List<TypedPart> = emptyList(),
)

/** What a person types: a payment, an exchange, a fee or what an amount was made of. */
@Serializable
data class TypedRecord(
    val time: EventTime,
    val description: String,
    val lines: List<TypedLine>,
    val attributes: Map<String, String> = emptyMap(),
    /** It only says what an amount was made of: it never decides an amount, a date or a description. */
    val onlyItemises: Boolean = false,
    /** The record to change, or null to add one. */
    val key: SourceKey? = null,
)

/** Stands, in a decision of the same request, for the record that `typed[index]` of the request saves. */
fun typedRecordId(index: Int): Long = -1L - index

internal class SavedTyped(
    val key: SourceKey,
    val record: Long,
)

private val contentJson = Json

/** Adds or changes a typed record inside a request. One that says what it said before is left alone. */
internal suspend fun MoneyManagerDatabase.saveTypedRecord(
    typed: TypedRecord,
    at: ChangeStamp,
): SavedTyped {
    requireValid(typed)
    val key = typed.key ?: return addTypedRecord(typed, newChange(at), at)
    val source = requireNotNull(sourceLifecycleQueries.typedSource(key.value).awaitAsOneOrNull()) { "There is no such typed record" }
    require(!sourceLifecycleQueries.isSourceRemoved(source).awaitAsOne()) { "Restore the record before changing it" }
    require(sourceLifecycleQueries.hasTypedContent(source).awaitAsOne()) { "This record can't be changed" }
    val previous = storedRecords(source, key).single()
    if (typedContent(source, Long.MAX_VALUE) == typed.copy(key = null)) return SavedTyped(key, previous.id)
    val change = newChange(at)
    preserveShown(listOf(previous.id), change)
    linkChange(change, source, SourceAction.READ_AGAIN)
    ledgerQueries.updateSourceTime(at.time.toString(), source)
    writeTypedRecord(source, previous.id, typed, change, previous)
    settle(change, listOf(previous.id))
    return SavedTyped(key, previous.id)
}

private suspend fun MoneyManagerDatabase.addTypedRecord(
    typed: TypedRecord,
    change: Long,
    at: ChangeStamp,
): SavedTyped {
    val source = newTypedSource(change, at)
    val record = insertTypedRecord(source, typed, change)
    settle(change, listOf(record))
    return SavedTyped(SourceKey(sourceLifecycleQueries.sourceKey(source).awaitAsOne()), record)
}

/** A new record of the typed [source]. */
internal suspend fun MoneyManagerDatabase.insertTypedRecord(
    source: Long,
    typed: TypedRecord,
    change: Long,
): Long {
    ledgerQueries.insertRecord(source, typed.date().toString(), typed.description)
    val record = ledgerQueries.lastId().awaitAsOne()
    writeTypedRecord(source, record, typed, change, previous = null)
    return record
}

/** What the record said before [change], as it was asked for. */
internal suspend fun MoneyManagerDatabase.typedContent(
    source: Long,
    change: Long,
): TypedRecord? =
    sourceLifecycleQueries
        .typedContentBefore(source, change)
        .awaitAsOneOrNull()
        ?.let { contentJson.decodeFromString<TypedRecord>(it) }

private suspend fun MoneyManagerDatabase.requireValid(typed: TypedRecord) {
    require(typed.lines.isNotEmpty()) { "A record needs an amount" }
    require(typed.attributes.keys.none { it.isBlank() }) { "A detail needs a name" }
    for ([index, line] in typed.lines.withIndex()) {
        require(line.amount.compareTo(BigDecimal.ZERO) != 0) { "An amount can't be zero" }
        requireFitsLedger(line.amount)
        requireKind(line.asset, EntityKind.ASSET)
        when (val account = line.account) {
            is AnswerAccount.Known -> requireKind(account.account, EntityKind.ACCOUNT)
            is AnswerAccount.Fees -> requireKind(account.account, EntityKind.ACCOUNT)
            is AnswerAccount.New -> require(account.name.isNotBlank()) { "A new account needs a name" }
            AnswerAccount.Unknown -> Unit
        }
        line.feeOf?.let {
            require(it != index && it in typed.lines.indices && typed.lines[it].feeOf == null) { "A fee is of another amount" }
        }
        for (part in line.parts) {
            require(part.description.isNotBlank()) { "A part needs a description" }
            requireFitsLedger(part.amount)
        }
    }
    if (typed.onlyItemises) {
        require(typed.lines.all { it.parts.isNotEmpty() && !it.exchanged && it.feeOf == null }) {
            "What an amount was made of needs its parts and nothing else"
        }
    }
}

private fun TypedRecord.date(): LocalDate =
    when (time) {
        is EventTime.DateOnly -> time.date
        is EventTime.Exact -> time.instant.toLocalDateTime(TimeZone.UTC).date
    }

private class TypedAccount(
    val text: String,
    /** Null for one that is named only, or not at all. */
    val id: Long?,
    val asset: String,
)

/**
 * Writes all that [typed] says into [record]. A line of [previous] that has the same account and asset as one of the new
 * ones keeps its id, so that what was decided about it stays; any other is dropped as a new reading of a file drops one.
 */
private suspend fun MoneyManagerDatabase.writeTypedRecord(
    source: Long,
    record: Long,
    typed: TypedRecord,
    change: Long,
    previous: Record?,
) {
    val ledger = ledgerQueries
    val entities = entitiesQueries
    val accounts =
        typed.lines.map { line ->
            val symbol = assetsQueries.assetSymbol(line.asset).awaitAsOne()
            val id =
                when (val given = line.account) {
                    is AnswerAccount.Known -> given.account
                    is AnswerAccount.Fees -> feeAccountOf(given.account, change)
                    is AnswerAccount.New, AnswerAccount.Unknown -> null
                }
            val text =
                when {
                    id != null -> entities.entityName(id).awaitAsOne()
                    line.account is AnswerAccount.New -> line.account.name.trim()
                    else -> UNIDENTIFIED
                }
            TypedAccount(text, id, symbol)
        }
    val oldEntities = entities.sourceEntityRecords(source).awaitAsList()
    val kept = keptLines(previous, accounts)
    if (previous != null) {
        ledger.parkLines(record)
        for (line in previous.lines) {
            if (line.id !in kept.values) {
                dropCorrectedLine(line.id, change, recordContext(previous))
                continue
            }
            entities.clearLineAccountReport(line.id)
            entities.clearLineAccount(line.id)
            entities.clearLineThrough(line.id)
            assetsQueries.clearLineAssetReport(line.id)
            assetsQueries.clearLineAsset(line.id)
            ledger.clearLineExchanged(line.id)
            ledger.clearLineFee(line.id)
            attributesQueries.clearLineSubLines(line.id)
        }
        ledger.updateRecord(typed.date().toString(), typed.description, record)
        ledger.clearRecordAttributes(record)
        ledger.clearRecordInstant(record)
        ledger.clearOnlyItemises(record)
    }
    if (typed.onlyItemises) ledger.saveOnlyItemises(record)
    (typed.time as? EventTime.Exact)?.let { matchingEvidenceQueries.saveInstant(record, it.instant.toString()) }
    for ([name, value] in typed.attributes) {
        attributesQueries.insertAttributeName(name.trim())
        attributesQueries.saveRecordAttribute(record, attributesQueries.attributeNameId(name.trim()).awaitAsOne(), value)
    }
    val writer = ReportedEntityWriter(this, source)
    val lineIds =
        typed.lines.mapIndexed { position, line ->
            val account = accounts[position]
            val old = kept[position]
            val lineId =
                if (old == null) {
                    ledger.insertLine(record, source, position.toLong(), "CLAIMED", account.text, account.asset, line.amount.toString())
                    ledger.lastId().awaitAsOne()
                } else {
                    ledger.updateLine(position.toLong(), "CLAIMED", account.text, account.asset, line.amount.toString(), old)
                    old
                }
            if (line.exchanged) ledger.markLineExchanged(lineId)
            assetsQueries.saveLineAssetRecord(lineId, typedRecord(source, line.asset, EntityKind.ASSET))
            if (account.id != null) {
                entities.saveLineAccountRecord(lineId, typedRecord(source, account.id, EntityKind.ACCOUNT))
            } else if (line.account is AnswerAccount.New) {
                writer.storeAccount(AccountRecord(listOf(Fact(account.text)), emptyList()))?.let {
                    entities.saveLineAccountRecord(lineId, it)
                }
            }
            for ([index, part] in line.parts.withIndex()) {
                attributesQueries.saveSubLine(lineId, index.toLong(), part.description.trim(), part.amount.toLedgerUnits())
            }
            lineId
        }
    for ([position, line] in typed.lines.withIndex()) {
        line.feeOf?.let { ledger.saveLineFee(lineIds[position], lineIds[it]) }
    }
    refreshAccountRecognition(change)
    refreshAssetRecognition(change)
    if (previous != null && oldEntities.isNotEmpty()) {
        for (entity in oldEntities) entities.removeEntityRecord(entity)
        refreshAccountRecognition(change)
        refreshAssetRecognition(change)
    }
    sourceLifecycleQueries.saveTypedContent(source, change, contentJson.encodeToString(typed.copy(key = null)))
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
        -> this
    }
}
