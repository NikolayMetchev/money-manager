package com.moneymanager.presenter.checks

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.coroutines.ioDispatcher
import com.moneymanager.database.Ledger
import com.moneymanager.database.repository.repositories
import com.moneymanager.domain.model.ChangeStamp
import com.moneymanager.domain.model.accounts.AccountKey
import com.moneymanager.importdirectory.Change
import com.moneymanager.importdirectory.applyUnlessMoreOnCopy
import com.moneymanager.importdirectory.previewOnCopy
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.BalanceBreak
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.importengineapi.BalancePoint
import com.moneymanager.importengineapi.ImportRequest
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.RequestStatus
import com.moneymanager.importer.ComparisonReport
import com.moneymanager.importer.NotComparedReason
import com.moneymanager.importer.TotalPoint
import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.BalanceCheckRef
import com.moneymanager.presenter.core.ComparisonRef
import com.moneymanager.presenter.imports.uncoveredDays
import com.moneymanager.presenter.parts.Outcome
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.pay.PayYearRef
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.FormLine
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.presenter.why.consequences
import com.moneymanager.query.CheckLeg
import com.moneymanager.query.CheckQueries
import com.moneymanager.query.PayQueries
import com.moneymanager.query.QuestionRecord
import com.moneymanager.query.SourceCoverage
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.ToDoQueries
import com.moneymanager.reconciliation.PairedBy
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Duration.Companion.days

/** How many days on either side of an event ours are looked at, to start with. */
const val NEAR_DAYS = 3

/** The list of statement balances, and how many accounts of ours no statement gives one for. */
data class BalanceList(
    val part: CheckPart,
    val unchecked: Int,
)

/**
 * The pages of Checks. They read through `app/query`, and hand the engine one request for each answer. A comparison is
 * worked out as a whole, so it is kept until the database's mark changes.
 */
class ChecksPages(
    private val ledger: Ledger,
    private val stamp: () -> ChangeStamp,
) {
    private val database = ledger.database
    private val queries = CheckQueries(database)
    private val pay = PayQueries(database)
    private val words = ToDoQueries(database)
    private val sources = SourceQueries(database)
    private var reports: Map<String, ComparisonReport> = emptyMap()
    private var reportMark: String = ""
    private var balanceChecks: List<BalanceCheck>? = null
    private var balanceMark: String = ""

    /** The working out of all balances is kept until something is saved, so that asking for more of a page is quick. */
    private suspend fun statementBalances(): List<BalanceCheck> {
        val mark =
            database.read.ledgerQueries
                .mark()
                .awaitAsOne()
        balanceChecks?.takeIf { mark == balanceMark }?.let { return it }
        return queries.statementBalances().also {
            balanceChecks = it
            balanceMark = mark
        }
    }

    private suspend fun report(name: String): ComparisonReport {
        val mark =
            database.read.ledgerQueries
                .mark()
                .awaitAsOne()
        if (mark != reportMark) {
            reports = emptyMap()
            reportMark = mark
        }
        return reports[name] ?: queries.comparison(name).also { reports = reports + (name to it) }
    }

    /** What [people] have: everything of an account that isn't known, and what is on an account of theirs. */
    private suspend fun shownAccounts(people: Set<Long>): Set<Long> {
        if (people.isEmpty()) return emptySet()
        return words.owners().filterValues { owners -> owners.any { it in people } }.keys
    }

    private suspend fun checks(people: Set<Long>): List<BalanceCheck> {
        val all = statementBalances()
        if (people.isEmpty()) return all
        val shown = shownAccounts(people)
        return all.filter { check -> check.accountId == null || check.accountId in shown }
    }

    private suspend fun decimalsBySymbol(): Map<String, Int> =
        database.repositories.assets
            .assets()
            .associate { it.symbol to (it.decimals?.toInt() ?: 0) }

    suspend fun balances(people: Set<Long>): BalanceList {
        val checks = checks(people)
        return BalanceList(balanceLines(checks, decimalsBySymbol()), unchecked(people).size)
    }

    /** Our accounts that no statement gives a balance for. */
    suspend fun unchecked(people: Set<Long>): List<CheckLine> {
        val checked = statementBalances().mapNotNullTo(mutableSetOf()) { it.accountId }
        val shown = shownAccounts(people)
        return queries
            .withoutStatements(checked)
            .map { it.key to it.name }
            .mapNotNull { [key, name] ->
                val id = (key as AccountKey.Linked).id
                if (people.isNotEmpty() && id !in shown) null else CheckLine(AccountRef(id), name, "No statement gives a balance")
            }
    }

    /** Null if nothing states a balance for it any more. */
    suspend fun balance(
        ref: BalanceCheckRef,
        shown: BalanceShown = BalanceShown(),
    ): BalancePage? {
        val check =
            statementBalances().firstOrNull {
                it.accountId == ref.account && it.asset == ref.asset && (ref.account != null || it.account == ref.name)
            } ?: return null
        val decimals = decimalsBySymbol()[check.asset] ?: 0
        val legs = breakLegs(check, shown)
        val amountText = { value: BigDecimal -> figure(value, check.asset, decimals, Signs.NONE).toString() }
        val uncounted =
            check.accountId
                ?.let { queries.uncounted(it) }
                .orEmpty()
                .filter { it.asset == check.asset }
        val comparisons = if (check.breaks.isEmpty()) emptyList() else onlyInComparisons(check)
        val coverage = if (check.breaks.isEmpty() || check.accountId == null) null else sources.coverage()
        val found =
            check.breaks.map { broken ->
                val facts =
                    BreakFacts(
                        check.accountId,
                        broken,
                        broken.legs.mapNotNull(legs::get),
                        uncounted,
                        comparisons,
                        check.points,
                        coverage
                            ?.let {
                                val from = dayOf(broken.after.time).plus(1, DateTimeUnit.DAY)
                                val account = checkNotNull(check.accountId)
                                val stated = it.reaching(account, listOf(broken.after, broken.at))
                                uncoveredDays(stated, account, from, dayOf(broken.at.time))
                            }.orEmpty(),
                    )
                findings(facts, amountText)
            }
        val assetId =
            database.repositories.assets
                .assets()
                .firstOrNull { it.symbol == check.asset }
                ?.id
        val account = check.accountId?.let { FormAccount.Known(it, check.account) }
        val adds =
            check.breaks.map { broken ->
                if (account == null || assetId == null) null else payment(broken, account, assetId)
            }
        val later =
            check.points.lastOrNull()?.let { queries.unchecked(check.accountId, check.account, check.asset, it.time) } ?: 0
        val first =
            listOfNotNull(
                queries.firstDay(check.accountId, check.account, check.asset),
                check.points.firstOrNull()?.let { dayOf(it.time).toString() },
            ).minOrNull()
        return balancePage(check, BalanceRead(legs, found, adds, later, first, decimals, shown))
    }

    /** The amounts of every break, with the descriptions of those that are shown or could be what explains it. */
    private suspend fun breakLegs(
        check: BalanceCheck,
        shown: BalanceShown,
    ): Map<Long, CheckLeg> {
        val amounts = queries.legAmounts(check.breaks.flatMap { it.legs }).associateBy { it.id }
        val described =
            check.breaks.flatMap { broken ->
                val legs = broken.legs.mapNotNull(amounts::get)
                val [first, last] = shownParts(legs.size, shown.between[broken.key] ?: 0)
                legs.slice(first) + legs.slice(last) + candidates(legs, -broken.change)
            }
        return amounts + queries.legs(described.map { it.id }.distinct()).associateBy { it.id }
    }

    /** A file that states a balance covers the day that it states it for, even if nothing moved since. */
    private suspend fun SourceCoverage.reaching(
        account: Long,
        points: List<BalancePoint>,
    ): SourceCoverage {
        val days =
            points.mapNotNull { point ->
                point.lines
                    .firstOrNull()
                    ?.let { queries.sourceOfLine(it) }
                    ?.let { it to dayOf(point.time) }
            }
        return copy(
            accounts =
                accounts.map { covered ->
                    if (covered.id != account) return@map covered
                    covered.copy(
                        statements =
                            covered.statements.map { file ->
                                val stated = days.filter { it.first == file.source }.map { it.second }
                                file.copy(first = (stated + file.first).min(), last = (stated + file.last).max())
                            },
                    )
                },
        )
    }

    /** A payment of what [broken] is short of or has too much, between [account] and somebody, on the day it shows. */
    private fun payment(
        broken: BalanceBreak,
        account: FormAccount.Known,
        asset: Long,
    ): PaymentForm {
        val amount = broken.change.abs().toString()
        val ours = FormLine(account, amount, asset)
        val other = FormLine(amount = amount, asset = asset)
        // They have more than we do, so it came in.
        val cameIn = broken.change > BigDecimal.ZERO
        return PaymentForm(
            date = dayOf(broken.at.time).toString(),
            gave = listOf(if (cameIn) other else ours),
            received = listOf(if (cameIn) ours else other),
        )
    }

    private suspend fun onlyInComparisons(check: BalanceCheck): List<OnlyInComparison> {
        val account = check.accountId ?: return emptyList()
        return queries.comparisons().flatMap { name ->
            val report = report(name)
            if (report.links.none { it.account == account }) return@flatMap emptyList()
            val symbols =
                database.repositories.assets
                    .assets()
                    .associate { it.id to it.symbol }
            report.compared.onlyTheirs
                .filter { it.group == account && symbols[it.asset] == check.asset }
                .map { OnlyInComparison(name, it.movement, dayOf(it.time).toString(), it.amount, name) }
        }
    }

    private suspend fun read(
        name: String,
        people: Set<Long>,
        filter: ComparisonFilter = ComparisonFilter(),
    ): ComparisonRead {
        val assets = database.repositories.assets.assets()
        val report = report(name)
        val decided = report.links.flatMap { it.decisions } + report.noneOfOurs.flatMap { it.decisions }
        return ComparisonRead(
            name,
            report,
            database.read.queriesQueries.allAccountNames().let { query ->
                query.awaitAsList().associate { it.id to it.name }
            },
            assets.associate { it.id to it.symbol },
            assets.associate { it.id to (it.decimals?.toInt() ?: 0) },
            shownAccounts(people),
            queries.madeAt(decided),
            filter,
            if (filter.narrows) ignoredThat(report, filter) else null,
        )
    }

    /** The ignored events that [filter] leaves. They have no amounts compared, so their lines are read. */
    private suspend fun ignoredThat(
        report: ComparisonReport,
        filter: ComparisonFilter,
    ): Set<Long> {
        val links = report.links.associate { it.name to it.account }
        return recordsById(report.ignored.map { it.record })
            .values
            .filter { record ->
                record.lines.any { filter.matches(links[it.written] ?: it.account, it.asset, LocalDate.parse(record.date), it.amount) }
            }.mapTo(mutableSetOf()) { it.id }
    }

    suspend fun comparisons(people: Set<Long>): CheckPart =
        CheckPart(
            queries
                .comparisons()
                .map { name ->
                    val read = read(name, people)
                    val covered =
                        read.report.covered
                            ?.let { "${dayText(it.start)} to ${dayText(it.endInclusive)}" }
                            .orEmpty()
                    val says =
                        when {
                            read.report.links.isEmpty() && read.report.unlinked.isNotEmpty() -> "Whose are these?"
                            read.differing > 0 -> "${read.differing} differ"
                            read.report.unlinked.isNotEmpty() -> "Whose are these?"
                            else -> ""
                        }
                    CheckLine(ComparisonRef(name), name, covered, says)
                }.sortedWith(compareBy({ it.agrees }, { it.title.lowercase() })),
        )

    /** One line for each job and tax year, which opens the page of that year in Pay. */
    suspend fun totals(): CheckPart {
        val years = mutableMapOf<Pair<String, LocalDate>, MutableList<String>>()
        // A payslip's total of its own pay day starts on that day, so its record says which year it is in.
        val starts = pay.yearStarts()

        fun yearOf(point: TotalPoint) = starts[point.record] ?: dayOf(point.from)
        for (check in queries.allTotals()) {
            val wrong = (check.problems + check.disagreements.flatten()).map { yearOf(it) }.toSet()
            for (year in check.points.map { yearOf(it) }.distinct()) {
                val differing = years.getOrPut(check.subject to year) { mutableListOf() }
                if (year in wrong) differing += check.figure
            }
        }
        return CheckPart(
            years.entries
                .map { [key, figures] ->
                    val [subject, start] = key
                    val year = "${start.year}-${((start.year + 1) % CENTURY).toString().padStart(2, '0')}"
                    val says = figures.distinct().joinToString(", ")
                    CheckLine(PayYearRef(subject, start), "$subject, $year", "Payslips and P60s", says)
                }.sortedWith(compareBy({ it.agrees }, { it.title.lowercase() })),
        )
    }

    /** Null if there is no such comparison any more. */
    suspend fun comparison(
        name: String,
        people: Set<Long>,
        filter: ComparisonFilter = ComparisonFilter(),
    ): ComparisonPage? {
        if (name !in queries.comparisons()) return null
        val read = read(name, people, filter)
        val unlinked =
            read.report.notCompared
                .filter { it.reason == NotComparedReason.NOT_LINKED }
                .groupBy { it.account.orEmpty() }
                .mapValues { [_, lines] -> lines.map { it.record }.distinct().size }
        val suggestions = read.report.unlinked.associateWith { suggestedAccount(it, read.accounts) }
        val symbols =
            database.repositories.assets
                .assets()
                .associate { it.id to it.symbol }
        val assets =
            (
                read.report.compared.onlyTheirs + read.report.compared.onlyOurs +
                    read.report.compared.pairs
                        .flatMap { it.theirs }
            ).map { it.asset }
                .distinct()
                .map { AccountPick(it, symbols[it].orEmpty()) }
                .sortedBy { it.name }
        return read.page(unlinked, suggestions, read.report.sources.size).copy(assets = assets)
    }

    /** The first [limit] rows of one part. */
    suspend fun rows(
        name: String,
        people: Set<Long>,
        key: BucketKey,
        limit: Int,
        filter: ComparisonFilter = ComparisonFilter(),
    ): List<EventRow> {
        val read = read(name, people, filter)
        val [records, legs] = read.needs(key, limit)
        return read.rows(key, limit, recordsById(records), legsById(legs))
    }

    private suspend fun recordsById(ids: List<Long>): Map<Long, QuestionRecord> =
        if (ids.isEmpty()) emptyMap() else words.records(ids.distinct()).associateBy { it.id }

    private suspend fun legsById(ids: List<Long>): Map<Long, CheckLeg> =
        if (ids.isEmpty()) emptyMap() else queries.legs(ids.distinct()).associateBy { it.id }

    /** Null if the event is gone. */
    suspend fun event(
        name: String,
        record: Long,
        people: Set<Long>,
        withinDays: Int = NEAR_DAYS,
        allAssets: Boolean = false,
    ): EventPage? {
        if (name !in queries.comparisons()) return null
        val read = read(name, people)
        val report = read.report
        val words = recordsById(listOf(record))[record] ?: return null
        val compared = report.compared
        val pairs = compared.pairs.filter { pair -> pair.theirs.any { it.movement == record } }
        val unpaired = compared.onlyTheirs.filter { it.movement == record }
        val theirs = unpaired + pairs.flatMap { pair -> pair.theirs.filter { it.movement == record } }
        val ignored = report.ignored.firstOrNull { it.record == record }
        val adopted = report.adopted.firstOrNull { it.record == record }
        val says =
            when {
                ignored != null -> ignored.sourceReason?.let { "Their program says: $it." } ?: "You ignored it."
                adopted != null -> "Counted from theirs."
                unpaired.isNotEmpty() && pairs.isNotEmpty() -> "A part of this agrees. Only they have the rest."
                unpaired.isNotEmpty() -> "Only they have this."
                pairs.isNotEmpty() -> "It agrees with ours."
                else -> "It isn't compared."
            }

        // Ours near it, with what each is already paired with.
        val groups = theirs.mapTo(mutableSetOf()) { it.group }
        val assets = theirs.mapTo(mutableSetOf()) { it.asset }
        val time = theirs.minOfOrNull { it.time }
        val partnerOf =
            compared.pairs.flatMap { pair -> pair.ours.map { it.id to pair } }.toMap()
        val near =
            if (time == null) {
                emptyList()
            } else {
                (compared.pairs.flatMap { it.ours } + compared.onlyOurs + compared.beyond)
                    .filter {
                        it.group in groups && (allAssets || it.asset in assets) &&
                            abs((it.time - time).inWholeSeconds) <= withinDays.days.inWholeSeconds
                    }.sortedWith(compareBy({ it.time }, { it.id }))
            }
        val partners =
            near.mapNotNull { leg -> partnerOf[leg.id]?.theirs?.first()?.movement }.filter { it != record }
        val partnerWords = recordsById(partners)
        val legs = legsById(near.map { it.id })
        val lines =
            near.map { leg ->
                val pair = partnerOf[leg.id]
                val partner =
                    pair
                        ?.theirs
                        ?.first()
                        ?.movement
                        ?.takeIf { it != record }
                NearLine(
                    leg.movement,
                    leg.id,
                    shortDay(dayOf(leg.time).toString()),
                    legs[leg.id]?.description.orEmpty(),
                    read.account(leg.group),
                    read.amount(leg),
                    leg.amount.toString(),
                    read.asset(leg.asset),
                    partner?.let { id -> partnerWords[id]?.let { "Same as theirs of ${dayText(it.date)}" } },
                    pair?.by is PairedBy.Person,
                    leg.group,
                    leg.asset,
                    legs[leg.id]?.date.orEmpty(),
                    legs[leg.id]
                        ?.time
                        ?.toLocalDateTime(TimeZone.UTC)
                        ?.time
                        ?.toString()
                        .orEmpty(),
                )
            }

        // A statement of the account would be better than counting theirs, where there is none for the day.
        val uncovered =
            if (unpaired.isEmpty()) {
                null
            } else {
                val coverage = sources.coverage()
                unpaired
                    .firstOrNull { uncoveredDays(coverage, it.group, dayOf(it.time), dayOf(it.time)).isNotEmpty() }
                    ?.let { "Nothing covers ${dayText(it.time)} for ${read.account(it.group)}. A file of that account is better." }
            }

        val missing =
            unpaired
                .groupBy { read.asset(it.asset) }
                .mapValues { [_, of] -> of.fold(BigDecimal.ZERO) { sum, leg -> sum + leg.amount }.toString() }
        val linked = report.links.groupBy { it.name }
        val unlinked =
            words.lines
                .filter { linked[it.written]?.size != 1 }
                .map {
                    val asset = it.symbol ?: it.code
                    UnlinkedLine(it.id, it.written, "${it.written}  ${figure(it.amount, asset, read.decimals[it.asset] ?: 0)}")
                }
        val said = mutableListOf<SaidLine>()
        for (no in report.notTheSame.filter { it.record == record }) {
            val other =
                legsById(
                    compared.pairs
                        .flatMap { it.ours }
                        .plus(compared.onlyOurs)
                        .filter { it.movement == no.transaction }
                        .map { it.id },
                )
            val what = other.values.firstOrNull()?.let { "${it.description}, ${dayText(it.date)}" } ?: "one of ours"
            said += SaidLine("You said that it isn't $what", no.decisions)
        }
        ignored?.takeIf { it.decisions.isNotEmpty() }?.let { said += SaidLine("You ignored it", it.decisions) }
        adopted?.let { said += SaidLine("You counted it", it.decisions) }
        for (pair in pairs) {
            (pair.by as? PairedBy.Person)?.let { said += SaidLine("You said that these are the same", it.decisions) }
        }

        return EventPage(
            name,
            record,
            "${words.description}, ${dayText(words.date)}",
            says,
            words.lines.map {
                EventRow(
                    "l${it.id}",
                    SourcePlaceRef(null, it.id),
                    it.written,
                    "According to $name, ${words.sourceName}",
                    listOf(figure(it.amount, it.symbol ?: it.code, read.decimals[it.asset] ?: 0)),
                )
            },
            words.source,
            lines,
            missing,
            read.report.compared.onlyTheirs
                .plus(theirs)
                .associate { read.asset(it.asset) to (read.decimals[it.asset] ?: 0) },
            read.accounts.map { AccountPick(it.key, it.value) }.sortedBy { it.name.lowercase() },
            unlinked,
            partly = pairs.isNotEmpty() && unpaired.isNotEmpty(),
            ignorable = unpaired.isNotEmpty() && ignored == null && adopted == null,
            countable = unpaired.isNotEmpty() && pairs.isEmpty() && ignored == null && adopted == null,
            said,
            uncovered,
        )
    }

    /** What counting [records] would need first, and which of them it can't count. */
    suspend fun countPlan(
        name: String,
        people: Set<Long>,
        records: List<Long>,
    ): CountPlan {
        val read = read(name, people)
        val report = read.report
        val words = recordsById(records)
        val agreeing = report.compared.pairs.flatMapTo(mutableSetOf()) { pair -> pair.theirs.map { it.movement } }
        val [partly, countable] = records.partition { it in agreeing }
        val linked = report.links.groupBy { it.name }
        val unlinked =
            countable
                .asSequence()
                .flatMap { words[it]?.lines.orEmpty() }
                .filter { linked[it.written]?.size != 1 }
                .groupBy({ it.written }, { it.id })
                .map { [theirs, lines] -> UnlinkedName(theirs, lines) }
                .sortedBy { it.theirs.lowercase() }
        return CountPlan(
            countable,
            partly.map { id ->
                val what = words[id]?.let { "${it.description}, ${dayText(it.date)}" } ?: "One of them"
                "$what: a part agrees already, so counting it would not add what is missing"
            },
            unlinked,
            read.accounts.map { AccountPick(it.key, it.value) }.sortedBy { it.name.lowercase() },
        )
    }

    /** That their events [records] are our [transactions], or that they aren't. */
    suspend fun sameEvent(
        records: List<Long>,
        transactions: List<Long>,
        same: Boolean,
    ): Outcome {
        val ours = transactions.mapNotNull { queries.recordsOf(it).firstOrNull() }
        val decisions = records.flatMap { record -> ours.map { RequestDecision.SameEvent(record, it, same) } }
        return save("Save this", decisions)
    }

    /** Ignores their events, all as one change. */
    suspend fun ignore(records: List<Long>): Outcome = save("Ignore these", records.map { RequestDecision.Void(it, "Ignored") })

    /** Counts their events, with the account of ours of the lines that have none. It is always shown first. */
    suspend fun count(
        records: List<Long>,
        accounts: Map<Long, Long>,
    ): Outcome {
        val decisions =
            records.map { RequestDecision.Adopt(it) } +
                accounts.map { [line, account] -> RequestDecision.CorrectAccount(line, AnswerAccount.Known(account)) }
        return save("Count it", decisions, showFirst = true)
    }

    /** Says which of ours their accounts are, all as one change. */
    suspend fun link(
        comparison: String,
        links: Map<String, AnswerAccount>,
    ): Outcome =
        save(
            "Link these accounts",
            links.map { [name, account] -> RequestDecision.LinkComparisonAccount(comparison, name, account) },
        )

    /** Says that one of theirs is none of ours. */
    suspend fun noneOfOurs(
        comparison: String,
        name: String,
    ): Outcome = save("None of ours", listOf(RequestDecision.NoComparisonAccount(comparison, name)))

    /** Puts what a person reads where a statement's balance was misread. */
    suspend fun correctBalance(
        line: Long,
        typed: String,
    ): Outcome {
        val amount =
            typedAmount(typed, signed = true) as? TypedAmount.Amount
                ?: return Outcome.Refused("This isn't an amount")
        return save("Correct this balance", listOf(RequestDecision.CorrectAmounts(mapOf(line to amount.value))))
    }

    suspend fun undo(decisions: Set<Long>): Outcome = save("Undo this", decisions.map { RequestDecision.Withdraw(it) })

    /** Saves [decisions]. What changes beyond them is shown first, and always for [showFirst]. */
    private suspend fun save(
        title: String,
        decisions: List<RequestDecision>,
        showFirst: Boolean = false,
    ): Outcome =
        withContext(ioDispatcher) {
            val request = ImportRequest(time = stamp(), decisions = decisions)
            val preview =
                try {
                    if (showFirst) ledger.previewOnCopy(request) else ledger.applyUnlessMoreOnCopy(request, emptySet())
                } catch (refused: IllegalArgumentException) {
                    return@withContext Outcome.Refused(refused.message.orEmpty())
                }
            outcome(title, preview)
        }

    private fun outcome(
        title: String,
        preview: Change,
    ): Outcome =
        when (preview.report.status) {
            RequestStatus.SAVED -> {
                Outcome.Saved
            }

            RequestStatus.READY -> {
                Outcome.Ask(
                    Preview(title, consequences(preview.report)) {
                        val report = withContext(ioDispatcher) { preview.confirm() }
                        if (report.status == RequestStatus.SAVED) {
                            null
                        } else {
                            report.problems.firstOrNull() ?: "Something was saved meanwhile. Try again"
                        }
                    },
                )
            }

            else -> {
                Outcome.Refused(
                    preview.report.problems
                        .joinToString(" ")
                        .ifEmpty { "It could not be done" },
                )
            }
        }

    private companion object {
        const val CENTURY = 100
    }
}
