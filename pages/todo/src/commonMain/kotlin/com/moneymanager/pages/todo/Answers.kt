package com.moneymanager.pages.todo

import app.cash.sqldelight.Query
import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.db.DecisionKind
import com.moneymanager.core.db.sql.AllAccountNames
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import com.moneymanager.core.engine.AnswerAccount
import com.moneymanager.core.engine.ChosenFact
import com.moneymanager.core.engine.Edit
import com.moneymanager.core.engine.GapSuggestion
import com.moneymanager.core.engine.MatchSuggestion
import com.moneymanager.core.engine.RequestDecision
import com.moneymanager.core.engine.SuggestionKind
import com.moneymanager.core.engine.TypedFact
import com.moneymanager.core.engine.lostDecisionCandidates
import com.moneymanager.core.model.AccountIdentifier
import com.moneymanager.core.model.GapKind
import com.moneymanager.core.queries.Question
import com.moneymanager.core.queries.QuestionLine
import com.moneymanager.core.queries.QuestionRecord
import com.moneymanager.core.queries.QuestionSubject
import com.moneymanager.core.queries.ToDoQueries
import com.moneymanager.core.queries.UNRESOLVED_ASSET
import com.moneymanager.pages.parts.Signs
import com.moneymanager.pages.parts.figure
import com.moneymanager.regex.escapeRegex

/** How many records a lost correction is offered to. */
private const val CANDIDATES = 5

internal suspend fun accountPicks(names: Query<AllAccountNames>): List<Pick> =
    names.awaitAsList().map { Pick(it.id, it.name) }.sortedBy { it.name.lowercase() }

/** What is read for one question, to say it and to offer its answers. */
internal class PageContext(
    private val records: List<QuestionRecord>,
    private val decimals: Decimals,
    private val assets: List<Pick>,
    private val accounts: List<Pick>,
    private val suggested: List<GapSuggestion>,
    private val database: MoneyManagerDatabase,
) {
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
                shown.map { it.said((question.subject as? QuestionSubject.Whose)?.lines.orEmpty()) },
                putOffUntil = question.putOffUntil,
            )
        return when (val subject = question.subject) {
            is QuestionSubject.Gap -> gap(page, subject)
            is QuestionSubject.SetAside -> setAside(page, subject)
            is QuestionSubject.Matches -> matches(page, subject.suggestions)
            is QuestionSubject.SameAccount -> sameAccount(page, subject)
            is QuestionSubject.Unreadable -> unreadable(page, question, subject)
            is QuestionSubject.Lost -> lost(page, subject)
            is QuestionSubject.Whose -> whose(page, subject)
        }
    }

    /** What [this] says. With [asked] only the amounts of those lines are shown, which are the ones in question. */
    private fun QuestionRecord.said(asked: List<Long>): Said {
        val figures = lines.filter { it.id in asked }.map { it.figure(decimals) }.ifEmpty { amounts(decimals) }
        return Said(sourceName, day(date), description, figures, transaction)
    }

    private fun gap(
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
                    day(record.date),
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
            gap = GapForm(subject.name, part, lines, accounts.filter { it.id != account }, assets, first?.asset, account),
        )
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
                        is AnswerAccount.Fees -> "the fees"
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
        if (subject.reason == UNRESOLVED_ASSET) {
            val line = records.asSequence().flatMap { it.lines }.firstOrNull { it.asset == null && it.standing != "STATED" }
            val answers =
                if (line == null) {
                    emptyList()
                } else {
                    assets.map { asset ->
                        val lines = records.flatMap { it.lines }.filter { it.asset == null && it.code == line.code }
                        Answer(asset.name, decisions = lines.map { RequestDecision.CorrectAsset(it.id, asset.id) }, showFirst = true)
                    }
                }
            val code = line?.code.orEmpty()
            return page.copy(intro = "The sources say $code, which could be several assets.", meanwhile = meanwhile, answers = answers)
        }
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

    private fun matches(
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
                    val words = other.joinToString(" and ") { "${it.sourceName}, ${day(it.date)}, ${it.description}" }
                    yes(suggestion, words)
                } + Answer("None of them", decisions = apart)
            }
        return page.copy(meanwhile = "It may be counted twice until you say.", answers = answers)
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
                listOf(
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

    private fun unreadable(
        page: QuestionPage,
        question: Question,
        subject: QuestionSubject.Unreadable,
    ): QuestionPage =
        page.copy(
            intro = "${subject.reason}. ${subject.places.take(CANDIDATES).joinToString("; ")}",
            meanwhile = "They aren't counted.",
            answers = listOf(Answer("Leave them out", decisions = listOf(RequestDecision.CloseQuestion(question.ref)))),
        )

    private suspend fun lost(
        page: QuestionPage,
        subject: QuestionSubject.Lost,
    ): QuestionPage {
        val was = subject.content.record
        val candidates = ToDoQueries(database).records(database.lostDecisionCandidates(subject.decision, CANDIDATES))
        val decided = subject.content.decided.joinToString(", ") { decided(it.kind, it.value) }
        val answers =
            candidates.map { record ->
                Answer(
                    "${day(record.date)}, ${record.description}",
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
                        day(was.date),
                        was.description,
                        emptyList(),
                        null,
                    ),
                ),
            answers = answers,
        )
    }

    private fun whose(
        page: QuestionPage,
        subject: QuestionSubject.Whose,
    ): QuestionPage {
        val card = subject.card
        val institution = subject.institution
        val answers =
            accounts.map { account ->
                val edit =
                    if (card != null) {
                        Edit.AddFacts(account.id, listOf(TypedFact.AccountId(AccountIdentifier.CardLastFour(card))))
                    } else if (institution != null) {
                        Edit.InstitutionName(account.id, institution, subject.name)
                    } else {
                        Edit.Pattern(account.id, escapeRegex(subject.name))
                    }
                Answer(account.name, edits = listOf(edit), showFirst = true)
            }
        if (card != null) {
            return page.copy(
                intro = "No account is known to have this card. The answer holds for every payment with it, from any source.",
                meanwhile = "Those amounts are on no account.",
                answers = answers,
            )
        }
        val where = institution?.let { " in the files of $it" }.orEmpty()
        return page.copy(
            intro = "Several accounts could be ${subject.name}$where. The answer holds for every payment with that name.",
            meanwhile = "Those amounts are on no account.",
            answers = answers,
        )
    }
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
