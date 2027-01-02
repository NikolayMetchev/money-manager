package com.moneymanager.query

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.LostDecision
import com.moneymanager.database.sql.read.ledger.QuestionLines
import com.moneymanager.database.unpairedDecisions
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AccountSuggestion
import com.moneymanager.importengineapi.MatchSuggestion
import com.moneymanager.importengineapi.QuestionKind
import com.moneymanager.importengineapi.QuestionRef
import com.moneymanager.importer.MissingPayslip
import com.moneymanager.importer.NotListed
import com.moneymanager.importer.OpenGap
import com.moneymanager.importer.UnexplainedPay
import com.moneymanager.importer.closedQuestions
import com.moneymanager.importer.missingPayslips
import com.moneymanager.importer.notListed
import com.moneymanager.importer.openGaps
import com.moneymanager.importer.putOffQuestions
import com.moneymanager.importer.suggestions
import com.moneymanager.importer.unexplainedPay
import com.moneymanager.importer.unreadableQuestion
import com.moneymanager.observationmatcher.SuggestionKind
import com.moneymanager.observationmatcher.nameKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import tech.mappie.api.ObjectMappie

/** The length of "2026-12-25", which starts a time. */
private const val ISO_DATE_LENGTH = 10

/** How many records one query of To do names at most. */
private const val CHUNK = 500

/** One line of a record that a question shows. */
data class QuestionLine(
    val id: Long,
    val standing: String,
    /** The account as the source wrote it, and the one it is, if that is known. */
    val written: String,
    val account: Long?,
    val accountName: String?,
    /** The asset as the source wrote it, and the one it is, if that is known. */
    val code: String,
    val asset: Long?,
    val symbol: String?,
    val amount: BigDecimal,
    /** The amount of a payment that it is counted in, or null while it isn't. */
    val leg: Long?,
) {
    val own: Boolean get() = standing == "OWN"
}

data class QuestionRecord(
    val id: Long,
    val source: Long,
    val sourceName: String,
    val date: String,
    val description: String,
    val lines: List<QuestionLine>,
    /** The transaction that it is counted in, or null while it isn't counted. */
    val transaction: Long?,
)

/** A row or item that can't be read: how it is said, and where it is. */
data class UnreadPlace(
    val label: String,
    val spot: SourceSpot,
)

/** What a question is asked about. */
sealed interface QuestionSubject {
    /** The gaps of one name on one account, which are answered together. */
    data class Gap(
        val name: String,
        val account: String,
        val gaps: List<OpenGap>,
    ) : QuestionSubject

    /** An event whose records disagree, or name an asset that isn't known. */
    data class SetAside(
        val reason: String,
    ) : QuestionSubject

    /** "Are these one?": the suggestions that share a record are one question. */
    data class Matches(
        val suggestions: List<MatchSuggestion>,
    ) : QuestionSubject

    data class SameAccount(
        val suggestion: AccountSuggestion,
        val first: String,
        val second: String,
    ) : QuestionSubject

    /** Rows or items of a source that can't be read for one reason. */
    data class Unreadable(
        val source: String,
        val sourceId: Long,
        val reason: String,
        val places: List<UnreadPlace>,
    ) : QuestionSubject

    /** A decision that lost its target. */
    data class Lost(
        val decision: Long,
        val content: LostDecision,
    ) : QuestionSubject

    /** A name that could be several accounts, or the last digits of a card that no account has. */
    data class Whose(
        val institution: String?,
        val name: String,
        /** The card's last digits, where that is what no account has. It then holds for every source. */
        val card: String?,
        val lines: List<Long>,
    ) : QuestionSubject

    /** A code, or a name, that could be several assets, or none that is known. */
    data class WhichAsset(
        val institution: String?,
        val code: String,
        /** The provider's code that the lines carry, which then says which asset it is. */
        val providerCode: ProviderCodeRef?,
        val lines: List<Long>,
    ) : QuestionSubject

    /** A payment that a person typed and a statement of its account doesn't list. */
    data class NotListedPayment(
        val missing: NotListed,
        val account: String,
    ) : QuestionSubject

    /** A job whose pay isn't complete: payslips that are missing, and pay that none explains. */
    data class Pay(
        val job: String,
        val missing: List<MissingPayslip>,
        val unexplained: List<UnexplainedPay>,
    ) : QuestionSubject

    /** Payments from one account that another received, each with one candidate, which are answered together. */
    data class Pairs(
        val from: String,
        val to: String,
        val kind: SuggestionKind,
        val suggestions: List<MatchSuggestion>,
    ) : QuestionSubject

    /** A connection whose last download went wrong. */
    data class ConnectionFailed(
        val connection: String,
        val strategy: String,
        val reason: String,
        val happenedAt: String,
    ) : QuestionSubject

    /** A file added by hand that waits to be told which account it is for. */
    data class FileAccount(
        val source: Long,
        val name: String,
        val producedAt: String,
    ) : QuestionSubject

    /** Files in one directory of a folder that wait to be told which account they are for. */
    data class FolderAccount(
        val folder: Long,
        val folderName: String,
        /** Empty for the folder itself. */
        val directory: String,
        val paths: List<String>,
    ) : QuestionSubject

    /** Files of a folder that wait for one reason, so are no sources yet. */
    data class NotAdded(
        val reason: String,
        val files: List<WaitingFolderFile>,
    ) : QuestionSubject
}

data class ProviderCodeRef(
    val type: String,
    val code: String,
    val shareable: Boolean,
)

data class Question(
    val ref: QuestionRef,
    val subject: QuestionSubject,
    /** The records it is about, by id. */
    val records: List<Long>,
    /** The newest day of what it is about. */
    val date: String,
    /** The accounts it is about that are known, for the filter by person. */
    val accounts: Set<Long>,
    /** The first day on which it is asked again, if a person put it off. */
    val putOffUntil: LocalDate? = null,
) {
    val kind: QuestionKind get() = ref.kind

    /** How many payments one answer settles. */
    val settles: Int
        get() =
            maxOf(
                records.size,
                (subject as? QuestionSubject.Unreadable)?.places?.size ?: 0,
                (subject as? QuestionSubject.NotAdded)?.files?.size ?: 0,
                (subject as? QuestionSubject.FolderAccount)?.paths?.size ?: 0,
                (subject as? QuestionSubject.Pay)?.let { it.missing.size + it.unexplained.size } ?: 0,
            )
}

private object QuestionLineMapper : ObjectMappie<QuestionLines, QuestionLine>() {
    override fun map(from: QuestionLines): QuestionLine =
        mapping {
            QuestionLine::written fromProperty QuestionLines::account
            QuestionLine::account fromProperty QuestionLines::account_id
            QuestionLine::code fromProperty QuestionLines::asset
            QuestionLine::asset fromProperty QuestionLines::asset_id
            QuestionLine::leg fromProperty QuestionLines::leg_id
        }

    fun amount(text: String): BigDecimal = BigDecimal(text)
}

/** The To do place: what does the app need from me? */
class ToDoQueries(
    private val database: LedgerDatabase,
) {
    suspend fun lastAnswerAccount(
        gap: String,
        payer: Long,
    ): Long? =
        database.read.queriesQueries
            .lastAnswerAccount(gap, payer)
            .awaitAsOneOrNull()

    suspend fun ownLinesOnDays(dates: Collection<String>): List<OwnLine> =
        database.read.queriesQueries
            .ownLinesOnDays(dates)
            .awaitAsList()
            .map { OwnLine(it.account_id, it.asset_id, it.amount, it.event_date, it.record_id, it.matched || it.grouped) }

    suspend fun entitiesWithIdentifier(code: String): Set<Long> =
        database.read.queriesQueries
            .everyIdentifier()
            .awaitAsList()
            .filter { it.value_.equals(code, ignoreCase = true) }
            .mapTo(mutableSetOf()) { it.entity_id }

    /** Whether [name] is one that a person goes by. Such a name often stands for more than one of their accounts. */
    suspend fun isPersonName(name: String): Boolean {
        val people =
            database.read.queriesQueries
                .everyPerson()
                .awaitAsList()
                .mapTo(mutableSetOf()) { it.id }
        val key = nameKey(name)
        return database.read.queriesQueries
            .everyName()
            .awaitAsList()
            .any { it.entity_id in people && nameKey(it.name) == key }
    }

    suspend fun assetLabels(): Map<Long, String> =
        database.read.queriesQueries
            .everyAsset()
            .awaitAsList()
            .associate { it.id to if (it.name == it.symbol) it.symbol else "${it.name} (${it.symbol})" }

    suspend fun listedNear(
        accounts: Collection<Long>,
        from: String,
        to: String,
    ): List<Long> =
        database.read.queriesQueries
            .listedNear(accounts, from, to)
            .awaitAsList()

    private val sources = SourceQueries(database)
    private val gapsLock = Mutex()
    private var gapsAtMark: Pair<String, List<OpenGap>>? = null

    /** The badge and the page ask for the same gaps, even when their other questions differ. */
    private suspend fun gaps(): List<OpenGap> =
        gapsLock.withLock {
            val mark =
                database.read.ledgerQueries
                    .mark()
                    .awaitAsOne()
            gapsAtMark?.takeIf { it.first == mark }?.let { return@withLock it.second }
            val gaps = database.openGaps()
            if (database.read.ledgerQueries
                    .mark()
                    .awaitAsOne() == mark
            ) {
                gapsAtMark = mark to gaps
            }
            gaps
        }

    /**
     * Every question, the ones that a person put off included. [today] says which of those are due again. With [pay],
     * also the jobs whose pay isn't complete, which reads every amount of the ledger.
     */
    suspend fun questions(
        today: LocalDate,
        pay: Boolean = false,
    ): List<Question> {
        val holes = if (pay) database.missingPayslips() else emptyList()
        val paid = if (pay) database.unexplainedPay() else emptyList()
        val gaps = gaps()
        val suggestions = database.suggestions()
        val lost = database.unpairedDecisions()
        val unlisted = database.notListed()
        return database.transactionWithResult {
            val drafts =
                gapQuestions(gaps) +
                    setAsideQuestions() +
                    matchQuestions(suggestions.matches) +
                    accountQuestions(suggestions.accounts) +
                    unreadableQuestions() +
                    lost.map { Draft(QuestionSubject.Lost(it.decision, it.content), listOf(it.content.record.recordId)) } +
                    whoseQuestions() +
                    assetQuestions() +
                    notListedQuestions(unlisted) +
                    notAddedQuestions() +
                    fileAccountQuestions() +
                    connectionQuestions() +
                    payQuestions(holes, paid)
            finished(drafts, database.putOffQuestions(today))
        }
    }

    /** The questions that are about one of the records of a transaction. Set aside records are in none. */
    suspend fun aboutTransaction(
        transaction: Long,
        today: LocalDate,
    ): List<Question> {
        val records =
            database.transactionWithResult {
                database.read.ledgerQueries
                    .transactionRecords(transaction)
                    .awaitAsList()
                    .mapTo(mutableSetOf()) { it.id }
            }
        // Matching everything is only worth it when one of the records has a gap at all.
        val hasGap =
            records.any {
                database.read.reconciliationQueries
                    .gapsForRecord(it)
                    .awaitAsList()
                    .isNotEmpty()
            }
        val gaps = if (hasGap) database.openGaps() else emptyList()
        val suggested = database.suggestions().matches
        val unlisted = database.notListed(transaction)
        return database.transactionWithResult {
            val whose =
                (whoseQuestions() + assetQuestions()).filter { draft -> draft.records.any { it in records } }
            val drafts =
                notListedQuestions(unlisted) +
                    gapQuestions(gaps).filter { draft -> draft.records.any { it in records } } +
                    matchQuestions(suggested).filter { draft -> draft.records.any { it in records } } +
                    whose
            finished(drafts, database.putOffQuestions(today))
        }
    }

    /** The name of the question about the event that [record] is the oldest of, or null if it is counted by now. */
    suspend fun aboutEvent(record: Long): QuestionRef? {
        val event =
            database.read.queriesQueries
                .eventRecords(record)
                .awaitAsList()
        if (event.isEmpty()) return null
        // One that waits for its asset is asked about by the code, which may hold other events too.
        val asset = database.transactionWithResult { assetQuestions() }.firstOrNull { draft -> draft.records.any { it in event } }
        if (asset != null) return ref(asset.subject, emptyList())
        val drafts = database.transactionWithResult { setAsideQuestions() }
        val asked = drafts.indexOfFirst { draft -> draft.records.any { it in event } }
        if (asked < 0) return ref(QuestionSubject.SetAside(""), records(event))
        return refs(drafts, records(drafts.flatMap { it.records }.distinct()).associateBy { it.id })[asked]
    }

    /** What the records of a question say, the oldest first. */
    suspend fun records(ids: List<Long>): List<QuestionRecord> =
        database.transactionWithResult {
            val names = mutableMapOf<Long, String>()
            val lines =
                ids
                    .chunked(CHUNK)
                    .flatMap {
                        database.read.queriesQueries
                            .questionLines(it)
                            .awaitAsList()
                    }.groupBy { it.record_id }
            ids
                .chunked(CHUNK)
                .flatMap {
                    database.read.queriesQueries
                        .questionRecords(it)
                        .awaitAsList()
                }.map { record ->
                    QuestionRecord(
                        record.id,
                        record.source_id,
                        names.getOrPut(record.source_id) { sources.require(record.source_id).name },
                        record.event_date,
                        record.description,
                        lines[record.id].orEmpty().map(QuestionLineMapper::map),
                        record.transaction_id,
                    )
                }.sortedWith(compareBy<QuestionRecord> { it.date }.thenBy { it.id })
        }

    private class Draft(
        val subject: QuestionSubject,
        val records: List<Long>,
        /** The name of the question, where its records don't give it. */
        val ref: QuestionRef? = null,
    )

    /** Adds to each question what its records say of it: its name, its day and its accounts. */
    private suspend fun finished(
        drafts: List<Draft>,
        putOff: Map<QuestionRef, LocalDate>,
    ): List<Question> {
        val records = records(drafts.flatMap { it.records }.distinct()).associateBy { it.id }
        val refs = refs(drafts, records)
        return drafts.mapIndexed { index, draft ->
            val about = draft.records.mapNotNull(records::get)
            val ref = refs[index]
            val accounts =
                when (val subject = draft.subject) {
                    is QuestionSubject.SameAccount -> setOf(subject.suggestion.first, subject.suggestion.second)
                    else -> about.flatMap { record -> record.lines.mapNotNull { it.account } }.toSet()
                }
            val date =
                when (val subject = draft.subject) {
                    is QuestionSubject.ConnectionFailed -> {
                        subject.happenedAt.take(ISO_DATE_LENGTH)
                    }

                    is QuestionSubject.FileAccount -> {
                        subject.producedAt.take(ISO_DATE_LENGTH)
                    }

                    is QuestionSubject.Pay -> {
                        (subject.missing.map { it.payDay } + subject.unexplained.map { it.date }).maxOrNull()?.toString().orEmpty()
                    }

                    else -> {
                        about.maxOfOrNull { it.date } ?: (subject as? QuestionSubject.Lost)
                            ?.content
                            ?.record
                            ?.date
                            .orEmpty()
                    }
                }
            Question(ref, draft.subject, draft.records, date, accounts, putOff[ref])
        }
    }

    /**
     * The name of each, which no other has. Questions that read the same, such as two trades of one day, are told apart by
     * their amounts, and those that are alike in that too are numbered.
     */
    private fun refs(
        drafts: List<Draft>,
        records: Map<Long, QuestionRecord>,
    ): List<QuestionRef> {
        val said = drafts.map { draft -> draft.ref ?: ref(draft.subject, draft.records.mapNotNull(records::get)) }
        val shared = said.repeated()
        val exact =
            drafts.zip(said) { draft, ref ->
                if (ref !in shared) return@zip ref
                val amounts =
                    draft.records
                        .mapNotNull(records::get)
                        .flatMap { it.lines }
                        .map { "${it.written} ${it.amount}" }
                ref.copy(subject = (listOf(ref.subject) + amounts.sorted()).joinToString("\n"))
            }
        val alike = exact.repeated()
        val seen = mutableMapOf<QuestionRef, Int>()
        return exact.map { ref ->
            if (ref !in alike) return@map ref
            val number = (seen[ref] ?: 0) + 1
            seen[ref] = number
            ref.copy(subject = "${ref.subject}\n$number")
        }
    }

    private fun List<QuestionRef>.repeated(): Set<QuestionRef> = groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    /** A name for the question that stays when a source is read again: no ids in it. */
    private fun ref(
        subject: QuestionSubject,
        records: List<QuestionRecord>,
    ): QuestionRef {
        fun said() = records.map { "${it.date} ${it.description}" }.sorted().joinToString("\n")
        return when (subject) {
            is QuestionSubject.Gap -> {
                QuestionRef(QuestionKind.GAP, "${subject.account}\n${subject.name}")
            }

            is QuestionSubject.SetAside -> {
                QuestionRef(QuestionKind.SET_ASIDE, said())
            }

            is QuestionSubject.Matches -> {
                QuestionRef(QuestionKind.SAME_EVENT, said())
            }

            is QuestionSubject.SameAccount -> {
                QuestionRef(QuestionKind.SAME_ACCOUNT, listOf(subject.first, subject.second).sorted().joinToString("\n"))
            }

            is QuestionSubject.Unreadable -> {
                error("It is named where it is found")
            }

            is QuestionSubject.Lost -> {
                val was = subject.content.record
                val decided = subject.content.decided.joinToString { it.kind.name }
                QuestionRef(QuestionKind.LOST_DECISION, "${was.date} ${was.description}\n$decided")
            }

            is QuestionSubject.Whose -> {
                QuestionRef(
                    QuestionKind.WHOSE_ACCOUNT,
                    subject.card?.let { "card\n$it" } ?: "${subject.institution.orEmpty()}\n${subject.name}",
                )
            }

            is QuestionSubject.WhichAsset -> {
                val code = subject.providerCode?.let { "${it.type}\n${it.code}" }
                QuestionRef(QuestionKind.WHICH_ASSET, code ?: "${subject.institution.orEmpty()}\n${subject.code}")
            }

            is QuestionSubject.NotListedPayment -> {
                val amounts = records.flatMap { it.lines }.map { "${it.written} ${it.amount}" }.sorted()
                QuestionRef(QuestionKind.NOT_LISTED, (listOf(said()) + amounts).joinToString("\n"))
            }

            is QuestionSubject.NotAdded -> {
                QuestionRef(QuestionKind.SOURCE, subject.reason)
            }

            is QuestionSubject.Pay -> {
                QuestionRef(QuestionKind.PAY, subject.job)
            }

            is QuestionSubject.Pairs -> {
                QuestionRef(QuestionKind.SAME_EVENT, listOf("pairs", subject.from, subject.to, subject.kind).joinToString("\n"))
            }

            is QuestionSubject.ConnectionFailed -> {
                QuestionRef(QuestionKind.SOURCE, "connection\n${subject.connection}")
            }

            is QuestionSubject.FileAccount -> {
                QuestionRef(QuestionKind.SOURCE, "account\n${subject.name}\n${subject.producedAt}")
            }

            is QuestionSubject.FolderAccount -> {
                QuestionRef(QuestionKind.SOURCE, "account\n${subject.folderName}\n${subject.directory}")
            }
        }
    }

    private fun payQuestions(
        missing: List<MissingPayslip>,
        unexplained: List<UnexplainedPay>,
    ): List<Draft> =
        (missing.map { it.subject } + unexplained.map { it.subject }).distinct().map { job ->
            val holes = missing.filter { it.subject == job }
            val paid = unexplained.filter { it.subject == job }
            // The payslip before each hole says whose accounts it is about, and the days say how new it is.
            Draft(QuestionSubject.Pay(job, holes, paid), holes.map { it.after })
        }

    private suspend fun gapQuestions(gaps: List<OpenGap>): List<Draft> {
        if (gaps.isEmpty()) return emptyList()
        val records = records(gaps.map { it.record }.distinct()).associateBy { it.id }
        return gaps
            .groupBy { gap ->
                val own = records[gap.record]?.lines?.firstOrNull { it.own }
                (own?.accountName ?: own?.written.orEmpty()) to gap.name
            }.map { [key, grouped] ->
                Draft(QuestionSubject.Gap(key.second, key.first, grouped), grouped.map { it.record })
            }
    }

    private suspend fun setAsideQuestions(): List<Draft> =
        database.read.queriesQueries
            .setAsideList(Long.MAX_VALUE)
            .awaitAsList()
            // Which asset it is, is asked once for each code.
            .filter { it.reason != UNRESOLVED_ASSET }
            .groupBy { it.event_record_id to it.reason }
            .map { [key, records] ->
                Draft(QuestionSubject.SetAside(key.second), records.map { it.record_id })
            }

    /**
     * Suggestions that share a record are one question. Pairs between the same two accounts, each with one candidate,
     * are one question together.
     */
    private suspend fun matchQuestions(matches: List<MatchSuggestion>): List<Draft> {
        val groups = mutableListOf<MutableList<MatchSuggestion>>()
        val of = mutableMapOf<Long, MutableList<MatchSuggestion>>()
        for (match in matches) {
            val joined = match.records.mapNotNull(of::get).distinct()
            val group = joined.firstOrNull() ?: mutableListOf<MatchSuggestion>().also(groups::add)
            for (other in joined.drop(1)) {
                group += other
                groups.remove(other)
                other.forEach { moved -> moved.records.forEach { of[it] = group } }
            }
            group += match
            match.records.forEach { of[it] = group }
        }
        val between = pairsBetween(groups.mapNotNull { it.singleOrNull() })
        val together = between.flatMapTo(mutableSetOf()) { it.suggestions }
        return between.map { pairs -> Draft(pairs, pairs.suggestions.flatMap { it.records }) } +
            groups
                .filter { group -> group.singleOrNull()?.let { it !in together } != false }
                .map { group -> Draft(QuestionSubject.Matches(group), group.flatMap { it.records }.distinct()) }
    }

    /** The pairs of [single] that two or more of are between the same accounts, by who paid and who received. */
    private suspend fun pairsBetween(single: List<MatchSuggestion>): List<QuestionSubject.Pairs> {
        val plain = single.filter { it.kind != SuggestionKind.LINES_ADD_UP && it.records.size == 2 }
        if (plain.size < 2) return emptyList()
        val records = records(plain.flatMap { it.records }).associateBy { it.id }
        return plain
            .mapNotNull { suggestion ->
                val own = suggestion.records.map { records[it]?.lines?.firstOrNull { line -> line.own } }
                val paid = own.firstOrNull { it != null && it.amount < BigDecimal.ZERO } ?: return@mapNotNull null
                val received = own.firstOrNull { it != null && it.amount > BigDecimal.ZERO } ?: return@mapNotNull null
                val from = paid.account ?: return@mapNotNull null
                val to = received.account ?: return@mapNotNull null
                if (from == to) return@mapNotNull null
                Triple(Triple(from, to, suggestion.kind), paid.accountName.orEmpty() to received.accountName.orEmpty(), suggestion)
            }.groupBy { it.first }
            .values
            .filter { it.size > 1 }
            .map { same ->
                val [from, to] = same.first().second
                QuestionSubject.Pairs(from, to, same.first().third.kind, same.map { it.third })
            }
    }

    private suspend fun accountQuestions(suggestions: List<AccountSuggestion>): List<Draft> {
        if (suggestions.isEmpty()) return emptyList()
        val names =
            database.read.queriesQueries
                .allAccountNames()
                .awaitAsList()
                .associate { it.id to it.name }
        return suggestions.map {
            Draft(QuestionSubject.SameAccount(it, names[it.first].orEmpty(), names[it.second].orEmpty()), it.records)
        }
    }

    private suspend fun unreadableQuestions(): List<Draft> {
        val queries = database.read.queriesQueries
        val closed = database.closedQuestions()
        val rows =
            queries.unreadRows(Long.MAX_VALUE).awaitAsList().map {
                val spot = SourceSpot.Row(RowPosition(it.sheet, it.row_number))
                Triple(it.source_id, it.reason, UnreadPlace("Row ${it.row_number + 1}", spot))
            }
        val items =
            queries.unreadItems(Long.MAX_VALUE).awaitAsList().map {
                Triple(it.source_id, it.reason, UnreadPlace("${it.url} ${it.path}", SourceSpot.Item(it.request_id, it.path)))
            }
        val names = mutableMapOf<Long, String>()
        return (rows + items)
            .groupBy({ it.first to it.second }, { it.third })
            .mapNotNull { [key, places] ->
                val [source, reason] = key
                val name = names.getOrPut(source) { sources.require(source).name }
                val question =
                    unreadableQuestion(
                        SourceKey(
                            database.read.sourceLifecycleQueries
                                .sourceKey(source)
                                .awaitAsOne(),
                        ),
                        reason,
                    )
                Draft(QuestionSubject.Unreadable(name, source, reason, places), emptyList(), question).takeIf { question !in closed }
            }
    }

    private suspend fun assetQuestions(): List<Draft> {
        val lines =
            database.read.queriesQueries
                .unrecognisedAssets()
                .awaitAsList()
        if (lines.isEmpty()) return emptyList()
        val codes =
            lines
                .asSequence()
                .map { it.asset_record_id }
                .distinct()
                .chunked(CHUNK)
                .toList()
                .flatMap {
                    database.read.queriesQueries
                        .recordIdentifiers(it)
                        .awaitAsList()
                }.filter { it.provider_code }
                .associate { it.entity_record_id to ProviderCodeRefMapper.map(it) }
        return lines
            .groupBy { line ->
                val code = codes[line.asset_record_id]
                if (code != null) Triple(null, code.code, code) else Triple(line.institution, line.asset, null)
            }.map { [key, grouped] ->
                val [institution, name, code] = key
                Draft(
                    QuestionSubject.WhichAsset(institution, name, code, grouped.map { it.id }),
                    grouped.map { it.record_id }.distinct(),
                )
            }
    }

    private suspend fun notListedQuestions(missing: List<NotListed>): List<Draft> {
        if (missing.isEmpty()) return emptyList()
        val closed = database.closedQuestions()
        val names =
            database.read.queriesQueries
                .allAccountNames()
                .awaitAsList()
                .associate { it.id to it.name }
        val records = records(missing.map { it.record }).associateBy { it.id }
        return missing.mapNotNull { one ->
            val subject = QuestionSubject.NotListedPayment(one, names[one.account].orEmpty())
            val ref = ref(subject, listOfNotNull(records[one.record]))
            Draft(subject, listOf(one.record), ref).takeIf { ref !in closed }
        }
    }

    private suspend fun notAddedQuestions(): List<Draft> {
        val [unknown, other] =
            database.read.queriesQueries
                .waitingFolderFiles()
                .awaitAsList()
                .partition { it.reason == ACCOUNT_NOT_CHOSEN }
        return unknown
            .groupBy { Triple(it.folder_id, it.folder, it.path.substringBeforeLast('/', "")) }
            .map { [key, files] ->
                val [folder, name, directory] = key
                Draft(QuestionSubject.FolderAccount(folder, name, directory, files.map { it.path }), emptyList())
            } +
            other
                .map(WaitingFolderFileMapper::map)
                .groupBy { it.reason }
                .map { [reason, files] -> Draft(QuestionSubject.NotAdded(reason, files), emptyList()) }
    }

    private suspend fun fileAccountQuestions(): List<Draft> =
        database.read.filesQueries
            .waitingAccountFiles()
            .awaitAsList()
            .map { Draft(FileAccountMapper.map(it), emptyList()) }

    private suspend fun connectionQuestions(): List<Draft> =
        database.read.strategiesQueries
            .connectionProblems()
            .awaitAsList()
            .map { Draft(ConnectionFailedMapper.map(it), emptyList()) }

    private suspend fun whoseQuestions(): List<Draft> {
        val cards =
            database.read.queriesQueries
                .unrecognisedCards()
                .awaitAsList()
                .associate { it.record_line_id to it.value_ }
        return database.read.queriesQueries
            .unrecognisedLines()
            .awaitAsList()
            .groupBy {
                val card = cards[it.id]
                if (card != null) Triple(null, "", card) else Triple(it.institution, it.account, null)
            }.map { [key, lines] ->
                val [institution, name, card] = key
                Draft(
                    QuestionSubject.Whose(institution, name, card, lines.map { it.id }),
                    lines.map { it.record_id }.distinct(),
                )
            }
    }
}

data class OwnLine(
    val account: Long,
    val asset: Long,
    val amount: String,
    val date: String,
    val record: Long,
    val alreadyPaired: Boolean,
)
