package com.moneymanager.presenter.imports

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.csvimporter.FileReading
import com.moneymanager.domain.model.ACCOUNT_NOT_CHOSEN
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.importdirectory.Question
import com.moneymanager.importdirectory.ServerAgreement
import com.moneymanager.importdirectory.reason
import com.moneymanager.importengineapi.AccountBalances
import com.moneymanager.importengineapi.BalanceBreak
import com.moneymanager.importengineapi.BalanceCheck
import com.moneymanager.importengineapi.ImportReport
import com.moneymanager.importengineapi.NewAccount
import com.moneymanager.importengineapi.SameAccountReason
import com.moneymanager.importengineapi.ShownAmount
import com.moneymanager.importengineapi.TransactionDifference
import com.moneymanager.presenter.parts.Figure
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Signs
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.figure
import com.moneymanager.query.RowPosition
import kotlinx.datetime.LocalDate

/** What is known beside a report, to say it in words. */
data class ReportContext(
    /** The places of each asset's amounts, by its code and by its name. */
    val decimals: Map<String, Int> = emptyMap(),
    /** The code of each asset, by its id. */
    val codes: Map<Long, String> = emptyMap(),
    /** One's own accounts, to choose from. */
    val accounts: List<Pair<Long, String>> = emptyList(),
    val accountNames: Map<Long, String> = emptyMap(),
    /** Where a source has a page. */
    val sourceIds: Map<SourceKey, Long> = emptyMap(),
    val sourceNames: Map<SourceKey, String> = emptyMap(),
    /** The page of each file that is asked about, where it is kept. */
    val questionSources: Map<Question, Long> = emptyMap(),
)

/** What a person can answer to a report before it is added. */
interface ReportAnswers {
    fun chooseAccount(
        question: Question,
        account: String,
    )

    fun chooseStrategy(
        question: Question,
        strategy: String,
    )

    fun leaveOut(question: Question)

    /** Lets the secrets of a held connection go to the servers that are asked about, and downloads it. */
    fun agree(agreement: ServerAgreement)

    fun same(
        first: Long,
        second: Long,
        yes: Boolean,
    )
}

/** What a report is of, which decides its title and buttons. */
enum class ReportKind(
    val before: String,
    val after: String,
    val confirm: String,
) {
    ADDING("What this will do", "What this did", "Add"),
    EDITING("Review changes", "Changes applied", "Apply"),
    REMOVING("What removing it will do", "What removing it did", "Remove"),
    RESTORING("What restoring it will do", "What restoring it did", "Restore"),
    REMOVING_SEVERAL("What removing them will do", "What removing them did", "Remove"),
    RESTORING_SEVERAL("What restoring them will do", "What restoring them did", "Restore"),
    UNDOING("What undoing it will do", "What undoing it did", "Undo"),
    MATCHING_RULES("Money Manager has improved", "Updated matching rules", "Accept"),
}

private const val MONTH_DAYS = 10

private const val UNRECONCILED = "Unreconciled"

/**
 * The words of a report. [report] is null when nothing would be saved. [notes] is what was left out or held back, by what
 * it is about. [saved] turns it into what was done.
 */
fun reportView(
    kind: ReportKind,
    report: ImportReport?,
    saved: Boolean,
    questions: List<Question> = emptyList(),
    notes: List<Pair<String, String>> = emptyList(),
    context: ReportContext = ReportContext(),
    answers: ReportAnswers? = null,
    extra: List<ReportSection> = emptyList(),
    /** What is told besides, and folded. */
    quiet: List<ReportSection> = emptyList(),
    confirm: PageAction? = null,
    dismiss: PageAction,
    undo: PageAction? = null,
    toAgree: List<ServerAgreement> = emptyList(),
): ReportView {
    val words = Words(report, context, saved)
    val agreements = if (saved) emptyList() else toAgree
    val asked = questions.takeUnless { saved }.orEmpty().map { words.question(it, answers) } + agreements.map { agreement(it, answers) }
    // A connection that is asked about isn't listed as left out too.
    val asking = agreements.map { it.connection }.toSet()
    val standsOut =
        extra +
            listOfNotNull(
                words.disappear(),
                words.unread(),
                words.leftOut(notes.filterNot { it.first in asking }),
                words.disagreements(),
                words.newAccounts(answers),
                words.alike(answers),
                words.waiting(),
            )
    val balances = words.balances()
    val folded = listOfNotNull(words.added(), words.changed(), words.newPayees(), words.sources())
    val problems = asked.size + standsOut.size
    val verdict =
        when (problems) {
            0 if report == null -> {
                "Nothing changes."
            }

            0 if kind == ReportKind.EDITING -> {
                report
                    ?.problems
                    .orEmpty()
                    .joinToString(" ")
                    .ifEmpty { if (saved) "The changes were applied." else "Ready to apply." }
            }

            0 if balances.any { it.says.isNotEmpty() } && balances.none { it.says.startsWith(UNRECONCILED) } -> {
                "All is well. Every row was read, nothing disappears, and every balance agrees."
            }

            0 -> {
                "All is well. Every row was read and nothing disappears."
            }

            1 -> {
                "One thing needs you."
            }

            else -> {
                "$problems things need you."
            }
        }
    val sources = report?.sources.orEmpty().size + questions.size
    return ReportView(
        if (saved) kind.after else kind.before,
        listOfNotNull(count(sources, "source").takeIf { sources > 0 }, words.period()).joinToString(", "),
        verdict,
        problems > 0,
        asked,
        balances,
        standsOut + folded + quiet,
        confirm,
        dismiss,
        undo,
    )
}

private fun agreement(
    agreement: ServerAgreement,
    answers: ReportAnswers?,
): ReportQuestion {
    val servers = agreement.servers.sorted().joinToString(" and ")
    return ReportQuestion(
        "${agreement.connection} asks another server",
        "Its secrets weren't given for $servers, so nothing was sent there. Agree only if you know that this is " +
            "the provider's.",
        listOf(PageAction("Send its secrets to $servers", writes = true) { answers?.agree(agreement) }),
    )
}

private class Words(
    val report: ImportReport?,
    val context: ReportContext,
    val saved: Boolean,
) {
    private val names = report?.sources.orEmpty().associate { it.source to it.name }

    /** The accounts that a statement is of, whose amounts say the most. */
    private val statements =
        report
            ?.statementAccounts
            .orEmpty()
            .map { it.name }
            .toSet() +
            report
                ?.newAccounts
                .orEmpty()
                .filter { it.statementOf.isNotEmpty() }
                .map { it.name }

    fun money(
        value: BigDecimal,
        asset: String,
        signs: Signs = Signs.CHANGE,
    ): Figure = figure(value, asset, context.decimals[asset] ?: 0, signs)

    fun period(): String? {
        val dates =
            report
                ?.differences
                .orEmpty()
                .mapNotNull { (it.after ?: it.before)?.date }
                .sorted()
        val first = dates.firstOrNull() ?: return null
        val from = day(first)
        val to = day(dates.last())
        return when {
            from == to -> "for ${dateText(from)}"
            from.year == to.year && from.month == to.month && to.day - from.day >= MONTH_DAYS -> "for ${monthAndYear(from)}"
            else -> "from ${dateText(from)} to ${dateText(to)}"
        }
    }

    private fun monthAndYear(date: LocalDate) = dateText(date).substringAfter(' ')

    fun question(
        question: Question,
        answers: ReportAnswers?,
    ): ReportQuestion {
        val name = question.file.location
        val reading = question.reading
        val leave = PageAction("Leave this file out", writes = true) { answers?.leaveOut(question) }
        val asked =
            when (reading) {
                is FileReading.CannotRead if reading.reason == ACCOUNT_NOT_CHOSEN -> {
                    ReportQuestion(
                        "Which account is $name for?",
                        question.reason(),
                        context.accounts.map { [_, account] ->
                            PageAction(account, writes = true) { answers?.chooseAccount(question, account) }
                        } +
                            leave,
                    )
                }

                is FileReading.Several -> {
                    ReportQuestion(
                        "Which strategy reads $name?",
                        "Several fit it",
                        reading.strategies.map { strategy ->
                            PageAction(strategy, writes = true) { answers?.chooseStrategy(question, strategy) }
                        } +
                            leave,
                    )
                }

                else -> {
                    ReportQuestion("$name isn't added", question.reason(), listOf(leave))
                }
            }
        return asked.copy(source = context.questionSources[question])
    }

    private fun source(keys: List<SourceKey>): String = keys.mapNotNull { names[it] }.distinct().joinToString(", ")

    private fun row(difference: TransactionDifference): ReportRow {
        val shown = checkNotNull(difference.after ?: difference.before)
        val amount = main(shown.amounts)
        val other = shown.amounts.firstOrNull { it != amount && it.account != amount?.account }
        return ReportRow(
            shown.description,
            date = dateText(day(shown.date)),
            about = listOfNotNull(amount?.account, other?.account).distinct().joinToString(" · "),
            amounts = listOfNotNull(amount?.let { money(it.amount, it.asset) }),
            note = source(difference.causedBy),
            transaction = difference.transaction.takeIf { saved && difference.after != null },
        )
    }

    /** The amount that stands for a payment: that of a statement's account, else what went out. */
    private fun main(amounts: List<ShownAmount>): ShownAmount? =
        amounts.firstOrNull { it.account in statements }
            ?: amounts.firstOrNull { it.amount < BigDecimal.ZERO }
            ?: amounts.firstOrNull()

    fun disappear(): ReportSection? {
        val gone = report?.differences.orEmpty().filter { it.after == null }
        if (gone.isEmpty()) return null
        return ReportSection(
            "gone",
            "${count(gone.size, "payment")} ${if (gone.size == 1) "disappears" else "disappear"}",
            gone.map(::row),
            standsOut = true,
        )
    }

    fun unread(): ReportSection? {
        val rows =
            report?.sources.orEmpty().flatMap { source ->
                source.unread.map {
                    ReportRow(
                        "Row ${it.row.row + 1} of ${context.sourceNames[source.source] ?: source.name}",
                        about = it.reason,
                        source = context.sourceIds[source.source],
                        at = RowPosition(it.row.sheet.toLong(), it.row.row.toLong()),
                    )
                }
            }
        if (rows.isEmpty()) return null
        return ReportSection("unread", "${count(rows.size, "row")} can't be read", rows, standsOut = true)
    }

    fun leftOut(notes: List<Pair<String, String>>): ReportSection? {
        if (notes.isEmpty()) return null
        return ReportSection(
            "left out",
            "${count(notes.size, "thing")} left out",
            notes.map { [subject, reason] -> ReportRow(subject, about = reason) },
            standsOut = true,
        )
    }

    fun disagreements(): ReportSection? {
        val rows =
            report?.statementAccounts.orEmpty().flatMap { account ->
                account.checks.flatMap { check ->
                    val before =
                        account.checksBefore
                            .firstOrNull { it.asset == check.asset }
                            ?.breaks
                            .orEmpty()
                    check.breaks.filterNot { before.has(it) }.map { ReportRow(short(account, check.asset, it)) }
                }
            }
        if (rows.isEmpty()) return null
        return ReportSection("balances", "A balance no longer agrees", rows, standsOut = true)
    }

    /** Whether the same difference was there, whatever payments lie between now. */
    private fun List<BalanceBreak>.has(broke: BalanceBreak) = any { it.at.time == broke.at.time && it.change.compareTo(broke.change) == 0 }

    private fun List<BalanceCheck>.holds(broke: BalanceBreak) = any { it.breaks.has(broke) }

    private fun short(
        account: AccountBalances,
        asset: String,
        broke: BalanceBreak,
    ): String {
        val amount = money(broke.change.abs(), asset, Signs.NONE)
        val which = if (broke.change > BigDecimal.ZERO) "short" else "over"
        return "${account.name} is $amount $which since ${dateText(day(broke.at.time.toString()))}"
    }

    fun balances(): List<BalanceLine> =
        report?.statementAccounts.orEmpty().flatMap { account ->
            account.balances.map { balance ->
                val code = balance.asset?.let { context.codes[it] } ?: balance.symbol
                val check = account.checks.firstOrNull { it.asset == code }
                val last = check?.points?.lastOrNull()
                val until = last?.let { dateText(day(it.time.toString())) }
                val newBreak =
                    check != null &&
                        check.breaks.any { broke -> !account.checksBefore.filter { before -> before.asset == code }.holds(broke) }
                val says =
                    when {
                        check == null || until == null -> ""
                        newBreak -> "Doesn't agree with the statement, $until"
                        check.breaks.isNotEmpty() -> "Still doesn't agree, as before"
                        check.unreconciled != null -> "$UNRECONCILED with the statement, $until"
                        else -> "Agrees with the statement, $until"
                    }
                BalanceLine(account.name, money(balance.after, code, Signs.BALANCE), says, differs = newBreak)
            }
        }

    fun newAccounts(answers: ReportAnswers?): ReportSection? {
        val own = report?.newAccounts.orEmpty().filter { it.statementOf.isNotEmpty() }
        if (own.isEmpty()) return null
        return ReportSection(
            "accounts",
            if (own.size == 1) "A new account" else "${own.size} new accounts",
            own.map { account ->
                ReportRow(
                    account.name,
                    about = (account.identifiers.map { "${it.first} ${it.second}" } + source(account.statementOf)).joinToString(" · "),
                    note = count(account.payments, "payment"),
                    choices = mergeChoices(account, answers),
                )
            },
            standsOut = true,
        )
    }

    /** Every account of one's own that a new one can be said to be. */
    private fun mergeChoices(
        account: NewAccount,
        answers: ReportAnswers?,
    ): List<PageAction> =
        if (saved) {
            emptyList()
        } else {
            context.accounts
                .filter { it.first != account.account }
                .map { [id, name] -> PageAction(name, writes = true) { answers?.same(account.account, id, yes = true) } }
        }

    fun alike(answers: ReportAnswers?): ReportSection? {
        val suggestions =
            report?.accountSuggestions.orEmpty().filter { it.reason == SameAccountReason.NEARLY_SAME_NAME }
        if (suggestions.isEmpty()) return null
        val new = report?.newAccounts.orEmpty().associate { it.account to it.name }

        fun named(id: Long) = new[id] ?: context.accountNames[id] ?: "another"
        return ReportSection(
            "alike",
            "Are these the same?",
            suggestions.map { suggestion ->
                // The new one goes into the one that is there.
                val [first, second] =
                    if (suggestion.first in new) suggestion.first to suggestion.second else suggestion.second to suggestion.first
                ReportRow(
                    "Is ${named(first)} the same as ${named(second)}?",
                    actions =
                        if (saved) {
                            emptyList()
                        } else {
                            listOf(
                                PageAction("Yes", writes = true) { answers?.same(first, second, yes = true) },
                                PageAction("No", writes = true) { answers?.same(first, second, yes = false) },
                            )
                        },
                )
            },
            standsOut = true,
        )
    }

    fun waiting(): ReportSection? {
        val report = report ?: return null
        val rows =
            report.setAside.groupBy { it.event }.values.map { records ->
                ReportRow("A payment isn't counted yet", about = records.first().reason)
            } +
                report.decisionsForReview.map { ReportRow("A change of yours has no payment any more") } +
                report.problems.map { ReportRow(it) }
        if (rows.isEmpty()) return null
        return ReportSection("waiting", "Left for you, in To do", rows, standsOut = true)
    }

    fun added(): ReportSection? {
        val new = report?.differences.orEmpty().filter { it.before == null }
        if (new.isEmpty()) return null
        return ReportSection(
            "added",
            "${count(new.size, "payment")} ${if (new.size == 1) "is" else "are"}${if (saved) " new" else " added"}",
            new.map(::row),
        )
    }

    fun changed(): ReportSection? {
        val changed = report?.differences.orEmpty().filter { it.before != null && it.after != null }
        if (changed.isEmpty()) return null
        return ReportSection(
            "changed",
            "${count(changed.size, "payment")} ${if (changed.size == 1) "changes" else "change"}",
            changed.map { difference ->
                val old = checkNotNull(difference.before)
                val new = checkNotNull(difference.after)
                val was = main(old.amounts)
                val now = main(new.amounts)
                val oldAccounts = old.amounts.mapTo(mutableSetOf()) { it.account }
                val newAccounts = new.amounts.mapTo(mutableSetOf()) { it.account }
                val says =
                    listOfNotNull(
                        "${oldAccounts.joinToString(" · ")} → ${newAccounts.joinToString(" · ")}"
                            .takeIf { oldAccounts != newAccounts },
                        "${money(was?.amount ?: BigDecimal.ZERO, was?.asset.orEmpty()).number} to"
                            .takeIf { was?.amount != now?.amount && was != null },
                        "${dateText(day(old.date))} to ${dateText(day(new.date))}"
                            .takeIf { old.date != new.date },
                        "was ${old.description}".takeIf { old.description != new.description },
                        "didn't happen".takeIf { new.voided && !old.voided },
                    )
                row(difference).copy(about = says.joinToString(", "))
            },
        )
    }

    fun newPayees(): ReportSection? {
        val payees = report?.newAccounts.orEmpty().filter { it.statementOf.isEmpty() }
        if (payees.isEmpty()) return null
        return ReportSection(
            "payees",
            count(payees.size, "new payee"),
            payees.map { ReportRow(it.name, note = count(it.payments, "payment")) },
        )
    }

    fun sources(): ReportSection? {
        val report = report ?: return null
        if (report.sources.isEmpty()) return null
        val rows =
            report.sources.map { source ->
                val payments = source.payments
                val says =
                    listOfNotNull(
                        "${payments.added} added".takeIf { payments.added > 0 },
                        "${payments.changed} changed".takeIf { payments.changed > 0 },
                        "${payments.removed} removed".takeIf { payments.removed > 0 },
                        "${payments.known} known already".takeIf { payments.known > 0 },
                        "${count(source.leftOut.size, "row")} left out".takeIf { source.leftOut.isNotEmpty() },
                    )
                ReportRow(
                    context.sourceNames[source.source] ?: source.name,
                    about = says.joinToString(", "),
                    source = context.sourceIds[source.source],
                )
            } +
                listOfNotNull(
                    report.paymentsInSeveral.takeIf { it > 0 }?.let {
                        ReportRow("$it of the ${count(report.transactionsMade.size, "payment")} added are in two of these")
                    },
                )
        return ReportSection("sources", "Where from", rows)
    }
}
