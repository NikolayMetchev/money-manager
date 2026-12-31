package com.moneymanager.presenter.todo

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.database.DecisionKind
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.domain.model.AccountIdentifier
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.GapKind
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importengineapi.AnswerAccount
import com.moneymanager.importengineapi.Edit
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importengineapi.MatchSuggestion
import com.moneymanager.importengineapi.RequestDecision
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.importengineapi.typedRecordId
import com.moneymanager.importer.GapSuggestion
import com.moneymanager.importer.feeRecord
import com.moneymanager.importer.lostDecisionCandidates
import com.moneymanager.observationmatcher.ChosenFact
import com.moneymanager.observationmatcher.SuggestionKind
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.imports.SourceRowRef
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.counted
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.dayText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.presenter.parts.shortDay
import com.moneymanager.presenter.pay.MissingPayRef
import com.moneymanager.presenter.pay.PaidWithoutRef
import com.moneymanager.presenter.transactions.AddPaymentRef
import com.moneymanager.presenter.transactions.FormAccount
import com.moneymanager.presenter.transactions.FormLine
import com.moneymanager.presenter.transactions.Joining
import com.moneymanager.presenter.transactions.Joins
import com.moneymanager.presenter.transactions.OwnAmount
import com.moneymanager.presenter.transactions.PaymentForm
import com.moneymanager.presenter.why.SourcePlaceRef
import com.moneymanager.query.NamedId
import com.moneymanager.query.Question
import com.moneymanager.query.QuestionLine
import com.moneymanager.query.QuestionRecord
import com.moneymanager.query.QuestionSubject
import com.moneymanager.query.SourceQueries
import com.moneymanager.query.ToDoQueries
import com.moneymanager.query.periodName
import com.moneymanager.regex.escapeRegex
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** How many records a question offers, or names. */
private const val CANDIDATES = 5

/** How many days either side a typed payment may be listed. */
private const val NEAR_DAYS = 3

/** The lines that a question is about, where it isn't about all of its records' amounts. */
private val QuestionSubject.lines: List<Long>
    get() =
        when (this) {
            is QuestionSubject.Whose -> lines
            is QuestionSubject.WhichAsset -> lines
            else -> emptyList()
        }

internal fun accountPicks(names: List<NamedId>): List<Pick> = names.map { Pick(it.id, it.name) }.sortedBy { it.name.lowercase() }

/** What is read for one question, to say it and to offer its answers. */
internal class PageContext(
    private val records: List<QuestionRecord>,
    private val decimals: Decimals,
    private val assets: List<Pick>,
    private val accounts: List<Pick>,
    private val suggested: List<GapSuggestion>,
    private val database: LedgerDatabase,
    private val joining: Joining,
) {
    private val queries = ToDoQueries(database)

    suspend fun page(
        question: Question,
        shown: List<QuestionRecord>,
    ): QuestionPage {
        val title = title(question, records.associateBy { it.id }, decimals)
        val page =
            QuestionPage(
                question.ref,
                title,
                "",
                "",
                shown.map { it.said(question.subject.lines) },
                putOffUntil = question.putOffUntil,
            )
        return when (val subject = question.subject) {
            is QuestionSubject.Gap -> gap(page, subject)
            is QuestionSubject.SetAside -> setAside(page, subject)
            is QuestionSubject.Matches -> matches(page, subject.suggestions)
            is QuestionSubject.WhichAsset -> whichAsset(page, subject)
            is QuestionSubject.NotListedPayment -> notListed(page, question, subject)
            is QuestionSubject.NotAdded -> notAdded(page, subject)
            is QuestionSubject.SameAccount -> sameAccount(page, subject)
            is QuestionSubject.Unreadable -> unreadable(page, question, subject)
            is QuestionSubject.Lost -> lost(page, subject)
            is QuestionSubject.Whose -> whose(page, subject)
            is QuestionSubject.Pay -> pay(page, subject)
            is QuestionSubject.Pairs -> pairs(page, subject)
            is QuestionSubject.ConnectionFailed -> connectionFailed(page, subject)
            is QuestionSubject.FileAccount -> fileAccount(page, subject)
            is QuestionSubject.FolderAccount -> folderAccount(page, subject, accounts)
        }
    }

    /** What [this] says. With [asked] only the amounts of those lines are shown, which are the ones in question. */
    private fun QuestionRecord.said(asked: List<Long>): Said {
        val figures = lines.filter { it.id in asked }.map { it.figure(decimals) }.ifEmpty { amounts(decimals) }
        val line = lines.firstOrNull { it.id in asked } ?: lines.firstOrNull { it.own } ?: lines.firstOrNull()
        val leg = line?.leg
        val opens = if (line != null && leg != null) SourcePlaceRef(leg, line.id) else SourceRef(source)
        return Said(sourceName, shortDay(date), description, figures, transaction, opens)
    }

    private suspend fun gap(
        page: QuestionPage,
        subject: QuestionSubject.Gap,
    ): QuestionPage {
        val byId = records.associateBy { it.id }
        val part = subject.gaps.first().kind == GapKind.PART
        val own =
            subject.gaps.mapNotNull { gap ->
                val record = byId[gap.record] ?: return@mapNotNull null
                record to (record.lines.firstOrNull { it.own } ?: return@mapNotNull null)
            }
        val lines =
            own.map { [record, line] ->
                val offered = suggested.firstOrNull { it.gap.record == record.id && it.gap.name == subject.name }
                GapLine(
                    record.id,
                    dayText(record.date),
                    line.figure(decimals),
                    record.transaction,
                    offered?.let { suggestion(it, subject.name) },
                )
            }
        val first = own.firstOrNull()?.second
        val account = first?.account
        val what = subject.name.lowercase()
        val where = subject.account
        return page.copy(
            intro = "$where says that ${counted(lines.size, "payment")} had a $what, and not how much it was.",
            meanwhile = if (part) "Until then the amounts include it." else "Until then only one side is counted.",
            said = emptyList(),
            gap =
                GapForm(
                    subject.name,
                    part,
                    lines,
                    accounts.filter { it.id != account },
                    assets,
                    first?.asset,
                    account,
                    last = account?.let { lastAnswer(subject.name, it) },
                ),
        )
    }

    private suspend fun lastAnswer(
        gap: String,
        payer: Long,
    ): Pick? {
        val last =
            queries.lastAnswerAccount(gap, payer) ?: return null
        return accounts.firstOrNull { it.id == last }
    }

    private fun suggestion(
        offered: GapSuggestion,
        gap: String,
    ): Answer {
        val named = accounts.associate { it.id to it.name }
        val symbols = assets.associate { it.id to it.name }
        val words =
            offered.lines.joinToString(" and ") { line ->
                val where =
                    when (val account = line.account) {
                        is AnswerAccount.Known -> named[account.account].orEmpty()
                        is AnswerAccount.Fees, is AnswerAccount.NewFees -> "the fees"
                        is AnswerAccount.New -> account.name
                        AnswerAccount.Unknown -> "Unidentified"
                    }
                val amount = figure(line.amount, symbols[line.asset].orEmpty(), decimals[line.asset] ?: 0, Signs.NONE)
                "$amount to $where"
            }
        return Answer("Use $words", decisions = listOf(RequestDecision.AnswerGap(offered.gap.record, gap, offered.lines)))
    }

    private fun setAside(
        page: QuestionPage,
        subject: QuestionSubject.SetAside,
    ): QuestionPage {
        val meanwhile = "Not counted yet."
        val owned = records.mapNotNull { record -> record.lines.firstOrNull { it.own }?.let { record to it } }
        val oneAccount = owned.map { it.second.account }.distinct().size == 1
        val right =
            owned.map { [record, line] ->
                val words = "${record.sourceName} is right"
                val detail = "${line.figure(decimals)}, ${record.description}"
                if (oneAccount) {
                    Answer(words, detail, decisions = listOf(RequestDecision.Believe(record.id, ChosenFact.AMOUNT)))
                } else {
                    Answer(words, detail, decisions = listOf(RequestDecision.CorrectAmounts(corrections(record.id, line))))
                }
            }
        val apart =
            Answer(
                "They are separate payments",
                decisions = records.drop(1).map { RequestDecision.SameEvent(records.first().id, it.id, false) },
            )
        return page.copy(
            intro = subject.reason + ".",
            meanwhile = meanwhile,
            answers = right + listOfNotNull(apart.takeIf { records.size > 1 }),
            form = somethingElse(),
        )
    }

    /** What the other records' amounts become when [line] of [record] is right: the same size, each the way it went. */
    private fun corrections(
        record: Long,
        line: QuestionLine,
    ): Map<Long, BigDecimal> {
        val size = line.amount.abs()
        return records
            .filter { it.id != record }
            .flatMap { it.lines }
            .filter { it.standing != "STATED" && it.asset == line.asset && it.amount.abs().compareTo(size) != 0 }
            .associate { it.id to if (it.amount < BigDecimal.ZERO) -size else size }
    }

    /**
     * The form, filled in with what the oldest record says. What a person types in it is newer than the sources, so it is
     * what counts, and joins them.
     */
    private fun somethingElse(): AddPaymentRef? {
        val first = records.firstOrNull() ?: return null
        val lines = first.lines.filter { it.standing != "STATED" && it.asset != null }
        val [out, into] = lines.partition { it.amount < BigDecimal.ZERO }
        if (out.isEmpty() || into.isEmpty()) return null

        fun formLine(line: QuestionLine): FormLine {
            val account = line.account
            val known =
                when {
                    account != null -> FormAccount.Known(account, line.accountWords)
                    line.written.isBlank() -> FormAccount.Nobody
                    else -> FormAccount.Typed(line.written)
                }
            return FormLine(known, line.amount.abs().toString(), line.asset)
        }
        val form =
            PaymentForm(
                date = first.date,
                description = first.description,
                gave = out.map(::formLine),
                received = into.map(::formLine),
            )
        val own =
            records.flatMap { it.lines }.filter { it.own }.mapNotNull { line ->
                val account = line.account ?: return@mapNotNull null
                val asset = line.asset ?: return@mapNotNull null
                OwnAmount(line.id, account, asset, line.amount < BigDecimal.ZERO)
            }
        return AddPaymentRef(form, Joins(first.id, own))
    }

    private fun pairs(
        page: QuestionPage,
        subject: QuestionSubject.Pairs,
    ): QuestionPage {
        val byId = records.associateBy { it.id }
        val lines =
            subject.suggestions.mapNotNull { suggestion ->
                val both = suggestion.records.mapNotNull(byId::get)
                val paid =
                    both.firstOrNull { record -> record.lines.any { it.own && it.amount < BigDecimal.ZERO } }
                        ?: return@mapNotNull null
                val received = both.firstOrNull { it.id != paid.id } ?: return@mapNotNull null
                PairLine(
                    listOf(paid.id, received.id),
                    dayText(paid.date),
                    "${paid.description}, received as ${received.description}",
                    paid.lines.first { it.own }.figure(decimals),
                    paid.transaction,
                    yes(suggestion, "Yes").first(),
                )
            }
        return page.copy(
            intro =
                "Each of these has one payment that it could be. Take the tick off any that isn't." +
                    if (subject.kind == SuggestionKind.ONE_EVENT_WITH_FEE) " What is left over in each is booked as a fee." else "",
            meanwhile = "They may be counted twice until you say.",
            said = emptyList(),
            more = 0,
            pairs = lines,
        )
    }

    private fun connectionFailed(
        page: QuestionPage,
        subject: QuestionSubject.ConnectionFailed,
    ): QuestionPage =
        page.copy(
            intro = "${subject.connection}, with ${subject.strategy}: ${subject.reason}",
            meanwhile = "Nothing new of it is added.",
            retry = subject.strategy,
            leads = listOf(Lead("Open Sources", Place.SOURCES)),
        )

    private fun fileAccount(
        page: QuestionPage,
        subject: QuestionSubject.FileAccount,
    ): QuestionPage =
        page.copy(
            intro = "${subject.name} doesn't say which account it is for.",
            meanwhile = "Nothing of it is added.",
            files = FileChoice(listOf(subject.name), accounts, source = subject.source),
            leads = listOf(Lead("Open Sources", Place.SOURCES)),
        )

    private suspend fun matches(
        page: QuestionPage,
        suggestions: List<MatchSuggestion>,
    ): QuestionPage {
        val byId = records.associateBy { it.id }
        val single = suggestions.singleOrNull()
        val apart =
            suggestions.flatMap { suggestion ->
                suggestion.records.drop(1).map { RequestDecision.SameEvent(suggestion.records.first(), it, false) }
            }
        val answers =
            if (single != null) {
                yes(single, "Yes, it is one payment") + Answer("No", decisions = apart)
            } else {
                suggestions.flatMap { suggestion ->
                    val other = suggestion.records.drop(1).mapNotNull(byId::get)
                    val words = other.joinToString(" and ") { "${it.sourceName}, ${dayText(it.date)}, ${it.description}" }
                    yes(suggestion, words)
                } + Answer("None of them", decisions = apart)
            }
        val both =
            single
                ?.records
                ?.mapNotNull { byId[it]?.transaction }
                ?.distinct()
                .orEmpty()
        val comparison = if (both.size == 2) joining.compare(both[0], both[1]) else null
        return page.copy(meanwhile = "It may be counted twice until you say.", answers = answers, comparison = comparison)
    }

    /** The rest was a fee that the account which paid paid. Null if nothing says which account that was. */
    private fun withFee(
        suggestion: MatchSuggestion,
        join: List<RequestDecision>,
        words: String,
    ): Answer? {
        val fee = suggestion.difference?.abs() ?: return null
        val paid =
            records
                .filter { it.id in suggestion.records }
                .firstNotNullOfOrNull { record ->
                    record.lines.firstOrNull { it.own && it.amount < BigDecimal.ZERO }?.let { record to it }
                } ?: return null
        val [record, line] = paid
        val account = line.account ?: return null
        val asset = line.asset ?: return null
        return Answer(
            "$words, and $fee was a fee",
            decisions = join + RequestDecision.SameEvent(typedRecordId(0), record.id, true),
            typed = listOf(feeRecord(LocalDate.parse(record.date), account, asset, fee)),
        )
    }

    private fun yes(
        suggestion: MatchSuggestion,
        words: String,
    ): List<Answer> {
        val first = suggestion.records.first()
        val join = suggestion.records.drop(1).map { RequestDecision.SameEvent(first, it, true) }
        return when (suggestion.kind) {
            SuggestionKind.ONE_EVENT_WITH_FEE -> {
                val rest = suggestion.difference?.toString().orEmpty()
                listOfNotNull(
                    withFee(suggestion, join, words),
                    Answer(
                        "$words, and I don't know what the other $rest was",
                        decisions = join + RequestDecision.DifferenceUnknown(first),
                    ),
                )
            }

            SuggestionKind.TWO_CURRENCIES -> {
                val exchanged =
                    suggestion.records
                        .mapNotNull { id -> records.firstOrNull { it.id == id }?.lines?.firstOrNull { it.own } }
                        .map { RequestDecision.Exchanged(it.id) }
                listOf(Answer(words, decisions = exchanged + join))
            }

            else -> {
                listOf(Answer(words, decisions = join))
            }
        }
    }

    private fun sameAccount(
        page: QuestionPage,
        subject: QuestionSubject.SameAccount,
    ): QuestionPage {
        val [first, second] = listOf(subject.suggestion.first, subject.suggestion.second)

        fun merge(
            name: String,
            stays: Long,
            goes: Long,
        ) = Answer("Yes, shown as $name", edits = listOf(Edit.Merge(goes, stays)), showFirst = true)

        return page.copy(
            intro = accountReason(subject.suggestion.reason) + ".",
            meanwhile = if (records.isEmpty()) "" else "What passed between them may be counted twice.",
            answers =
                listOf(
                    merge(subject.first, first, second),
                    merge(subject.second, second, first),
                    Answer("No, they are two", edits = listOf(Edit.NotSame(first, second))),
                ),
        )
    }

    private suspend fun lost(
        page: QuestionPage,
        subject: QuestionSubject.Lost,
    ): QuestionPage {
        val was = subject.content.record
        val candidates = queries.records(database.lostDecisionCandidates(subject.decision, CANDIDATES))
        val decided = subject.content.decided.joinToString(", ") { decided(it.kind, it.value) }
        val answers =
            candidates.map { record ->
                Answer(
                    "${dayText(record.date)}, ${record.description}",
                    record.amounts(decimals).joinToString(),
                    decisions = listOf(RequestDecision.Reapply(subject.decision, record.id)),
                    showFirst = true,
                )
            } + Answer("None. Forget the correction", decisions = listOf(RequestDecision.Withdraw(subject.decision)))
        return page.copy(
            intro = "You $decided. The source was read again, and what you corrected isn't there as it was.",
            meanwhile = "The correction holds nowhere until you say.",
            said =
                listOf(
                    Said(
                        "It was",
                        dayText(was.date),
                        was.description,
                        emptyList(),
                        null,
                    ),
                ),
            answers = answers,
        )
    }

    private suspend fun whose(
        page: QuestionPage,
        subject: QuestionSubject.Whose,
    ): QuestionPage {
        val card = subject.card
        val institution = subject.institution
        val asked = sameAmounts(subject.lines)
        // For each account, how many of the amounts its own statement has on the same day.
        val same =
            asked.values
                .flatten()
                .groupingBy { it }
                .eachCount()
        val answers =
            accounts.sortedByDescending { same[it.id] ?: 0 }.map { account ->
                val edit =
                    if (card != null) {
                        Edit.AddFacts(account.id, listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour(card))))
                    } else if (institution != null) {
                        Edit.InstitutionName(account.id, institution, subject.name)
                    } else {
                        Edit.Pattern(account.id, escapeRegex(subject.name))
                    }
                val has =
                    when (val count = same[account.id]) {
                        null -> ""
                        1 -> "Has one of these amounts on the same day"
                        else -> "Has $count of these amounts on the same days"
                    }
                Answer(account.name, has, edits = listOf(edit), showFirst = true)
            }
        if (card != null) {
            return page.copy(
                intro = "No account is known to have this card. The answer holds for every payment with it, from any source.",
                meanwhile = "Those amounts are on no account.",
                answers = answers,
                new =
                    NewThing(
                        "One that isn't in the app",
                        EntityKind.ACCOUNT,
                        listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour(card))),
                    ),
            )
        }
        val where = institution?.let { " in the files of $it" }.orEmpty()
        val person = queries.isPersonName(subject.name)
        val mayBeMore =
            if (person) {
                " It is a person's name, so these may be of more than one account: then choose some of them, and say which those are."
            } else {
                ""
            }
        return page.copy(
            intro = "Several accounts could be ${subject.name}$where. The answer holds for every payment with that name.$mayBeMore",
            meanwhile = "Those amounts are on no account.",
            answers = answers,
            split = splitForm(records, decimals, accounts, subject.lines, asked, open = person),
        )
    }

    /** For each line of [lines], the accounts with an available statement line of its amount on the same day. */
    private suspend fun sameAmounts(lines: List<Long>): Map<Long, Set<Long>> {
        val asking = records.filter { record -> record.lines.any { it.id in lines } }
        val asked = asking.flatMap { record -> record.lines.filter { it.id in lines && it.asset != null }.map { record.date to it } }
        if (asked.isEmpty()) return emptyMap()
        // Not the account whose statement asks: a card is another's than the one that says money came from it.
        val askers =
            asking.mapTo(mutableSetOf()) { it.id }
        val dates = asked.map { it.first }.distinct()
        val rows =
            queries.ownLinesOnDays(dates)
        val theirs = rows.filter { it.record in askers }.mapTo(mutableSetOf()) { it.account }
        val own =
            rows
                .filter { it.account !in theirs && !it.alreadyPaired }
                .groupBy { Triple(it.date, it.asset, BigDecimal(it.amount).toString()) }
                .mapValues {
                    it.value
                        .groupingBy { row -> row.account }
                        .eachCount()
                        .toMutableMap()
                }
        return asked
            .sortedBy { it.second.id }
            .associate { [date, line] ->
                val available = own[Triple(date, line.asset, line.amount.toString())] ?: return@associate line.id to emptySet()
                val accounts = available.filterValues { it > 0 }.keys
                accounts.forEach { account -> available[account] = available.getValue(account) - 1 }
                line.id to accounts
            }
    }

    private suspend fun whichAsset(
        page: QuestionPage,
        subject: QuestionSubject.WhichAsset,
    ): QuestionPage {
        val having =
            queries.entitiesWithIdentifier(subject.code)
        val provider = subject.providerCode
        // By name as well, as assets that share a code are shown alike.
        val named = queries.assetLabels()
        val answers =
            assets.sortedByDescending { it.id in having || it.name.equals(subject.code, ignoreCase = true) }.map { asset ->
                val institution = subject.institution
                val edit =
                    if (provider != null) {
                        val code = AssetIdentifier.ProviderCode(provider.type, provider.code, provider.shareable)
                        Edit.AddFacts(asset.id, listOf(TypedFact.AssetId(code)))
                    } else if (institution != null) {
                        Edit.InstitutionName(asset.id, institution, subject.code)
                    } else {
                        Edit.Pattern(asset.id, escapeRegex(subject.code))
                    }
                Answer(
                    named[asset.id].orEmpty(),
                    if (asset.id in having) "Has this code" else "",
                    edits = listOf(edit),
                    showFirst = true,
                )
            }
        val says = provider?.let { "${it.type} ${it.code}" } ?: subject.code
        return page.copy(
            intro = "The sources say $says, which isn't one asset. The answer holds for every amount with it.",
            meanwhile = "Not counted yet.",
            answers = answers,
            new =
                provider?.let {
                    NewThing(
                        "One that isn't in the app",
                        EntityKind.ASSET,
                        listOf(TypedFact.AssetId(AssetIdentifier.ProviderCode(it.type, it.code, it.shareable))),
                    )
                },
        )
    }

    private suspend fun notListed(
        page: QuestionPage,
        question: Question,
        subject: QuestionSubject.NotListedPayment,
    ): QuestionPage {
        val missing = subject.missing
        val typed = records.firstOrNull { it.id == missing.record } ?: return page
        val amount = typed.lines.firstOrNull { it.account == missing.account }?.amount ?: BigDecimal.ZERO
        val near =
            queries.listedNear(
                listOf(missing.account),
                missing.date.minus(DatePeriod(days = NEAR_DAYS)).toString(),
                missing.date.plus(DatePeriod(days = NEAR_DAYS)).toString(),
            )
        val candidates =
            queries
                .records(near)
                .filter { it.id != typed.id }
                .sortedBy { record ->
                    record.lines
                        .filter { it.account == missing.account }
                        .minOfOrNull { (it.amount - amount).abs() } ?: amount.abs()
                }.take(CANDIDATES)
        val joins =
            candidates.map { record ->
                Answer(
                    "It is this one: ${dayText(record.date)}, ${record.description}",
                    record.amounts(decimals).joinToString(),
                    decisions = listOf(RequestDecision.SameEvent(record.id, typed.id, true)),
                )
            }
        val key =
            SourceKey(
                SourceQueries(database).sourceKey(typed.source),
            )
        return page.copy(
            intro = "A statement of ${subject.account} for that day was read after you typed it, and doesn't list it.",
            meanwhile = "It is counted, and may be wrong.",
            answers =
                joins +
                    Answer("It didn't happen", "Takes away what you typed", removes = listOf(key)) +
                    Answer("It is right", "The statement left it out", decisions = listOf(RequestDecision.CloseQuestion(question.ref))),
        )
    }

    private fun pay(
        page: QuestionPage,
        subject: QuestionSubject.Pay,
    ): QuestionPage {
        val missing =
            subject.missing.map { hole ->
                val days = "${dateText(hole.firstDate)} to ${dateText(hole.lastDate)}"
                Said(
                    "Pay",
                    dateText(hole.payDay),
                    "${periodName(hole).replaceFirstChar { it.uppercase() }} is missing, $days",
                    emptyList(),
                    null,
                    MissingPayRef(subject.job, hole.payDay),
                )
            }
        val unexplained =
            subject.unexplained.map { paid ->
                val opens = PaidWithoutRef(subject.job, paid.transaction)
                val decimals = assets.firstOrNull { it.name == paid.asset }?.let { decimals[it.id] } ?: 0
                val amount = figure(paid.amount, paid.asset, decimals, Signs.NONE)
                Said("Pay", dateText(paid.date), "Paid, and no payslip", listOf(amount), paid.transaction, opens)
            }
        return page.copy(
            intro = "Open one to add its file, fill it in, or say that there was none.",
            meanwhile = "Its year doesn't add up, and the totals can't be checked over it.",
            said = missing + unexplained,
            saidTitle = "What is missing",
        )
    }

    private fun notAdded(
        page: QuestionPage,
        subject: QuestionSubject.NotAdded,
    ): QuestionPage {
        val more = subject.files.size - CANDIDATES
        val named = subject.files.take(CANDIDATES).joinToString("; ") { "${it.folder}/${it.path}" }
        val rest = if (more > 0) "; and $more more" else ""
        return page.copy(
            intro = "${subject.reason}. $named$rest",
            answers =
                subject.files.map { file ->
                    val label = if (subject.files.size == 1) "Ignore file" else "Ignore ${file.folder}/${file.path}"
                    Answer(label, ignoreFile = file)
                },
            meanwhile = "Nothing of them is added.",
            leads = listOf(Lead("Open Sources", Place.SOURCES)),
        )
    }
}

private fun folderAccount(
    page: QuestionPage,
    subject: QuestionSubject.FolderAccount,
    accounts: List<Pick>,
): QuestionPage {
    val where = listOf(subject.folderName, subject.directory).filter { it.isNotEmpty() }.joinToString("/")
    val count = subject.paths.size
    val these =
        if (count ==
            1
        ) {
            "1 file in $where doesn't say which account it is"
        } else {
            "$count files in $where don't say which account they are"
        }
    return page.copy(
        intro = "$these for.",
        meanwhile = "Nothing of them is added.",
        files = FileChoice(subject.paths, accounts, folder = subject.folder, directory = subject.directory, where = where),
        leads = listOf(Lead("Open Sources", Place.SOURCES)),
    )
}

/** What a decision said, after "You". */
private fun decided(
    kind: DecisionKind,
    value: String,
): String =
    when (kind) {
        DecisionKind.AMOUNT -> "changed an amount to $value"
        DecisionKind.DATE -> "changed the date"
        DecisionKind.DESCRIPTION -> "changed the description to \"$value\""
        DecisionKind.SAME_EVENT -> if (value == "1") "said that two are one" else "said that two aren't one"
        DecisionKind.VOID -> "said that it didn't happen"
        DecisionKind.ANSWER, DecisionKind.NOTHING_MISSING -> "answered what was missing"
        DecisionKind.CATEGORY, DecisionKind.NO_CATEGORY -> "chose a category"
        else -> "changed it"
    }

/** The rows that can't be read, each of which opens its source there. */
private fun unreadable(
    page: QuestionPage,
    question: Question,
    subject: QuestionSubject.Unreadable,
): QuestionPage =
    page.copy(
        intro =
            subject.reason +
                if (subject.places.size > CANDIDATES) ". The first $CANDIDATES of ${subject.places.size} are listed" else "",
        said =
            subject.places.take(CANDIDATES).map {
                Said(subject.source, "", it.label, emptyList(), null, SourceRowRef(subject.sourceId, it.spot))
            },
        saidTitle = "What can't be read",
        meanwhile = "They aren't counted.",
        answers = listOf(Answer("Leave them out", decisions = listOf(RequestDecision.CloseQuestion(question.ref)))),
    )
