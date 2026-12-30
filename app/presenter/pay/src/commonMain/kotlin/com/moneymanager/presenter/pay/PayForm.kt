package com.moneymanager.presenter.pay

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.SourceKey
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.importengineapi.FolderLink
import com.moneymanager.presenter.parts.TypedAmount
import com.moneymanager.presenter.parts.dateProblem
import com.moneymanager.presenter.parts.typedAmount
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.query.PayLineKind
import com.moneymanager.query.PossiblePayment
import kotlinx.datetime.LocalDate

/** A line of the form. [amount] is what was typed, without a sign: [kind] says which way it goes. */
data class FormLine(
    val id: Int,
    val kind: PayLineKind,
    val description: String,
    val account: String,
    val figure: String,
    val amount: String,
    /** What was read or typed before, to mark what was changed. */
    val was: String? = null,
    /** A second figure that it counts towards, as what is given up does beside the gross pay. */
    val also: String = "",
) {
    val changed: Boolean get() = was != null && was != amount
}

/** A total as the paper prints it. */
data class FormTotal(
    val figure: String,
    val account: String,
    val amount: String,
    /** What it would be, from the payslips: shown beside the field, and never put in it by itself. */
    val wouldBe: BigDecimal? = null,
    val was: String? = null,
)

/** What saving the form does. */
sealed interface FormMode {
    /** A payslip or document that there is nothing of yet. */
    data object Fill : FormMode

    /** Changes what was typed before. */
    data class Change(
        val key: SourceKey,
    ) : FormMode

    /** Types the page of a file that was misread. A payslip that runs on over more pages is all typed on the first. */
    data class Correct(
        val sourceId: Long,
        val pages: List<Int>,
        val folderLink: FolderLink? = null,
    ) : FormMode
}

/** What the form asks for of a job that there is nothing of yet. */
data class NewJob(
    /** The day that its years begin on, as typed. */
    val yearStarts: String,
    /** What there is to pay it in. */
    val assets: List<AssetName>,
)

/** A file that nothing read, which is typed: what kind of document it is and whose is chosen on the form. */
data class FromFile(
    val name: String,
    /** The jobs that there are, to say that it is one of theirs. */
    val jobs: List<JobName>,
)

data class JobName(
    val subject: String,
    val name: String,
)

/** What a person chose for a file that is typed. What isn't chosen is what the file's own words say. */
data class FileChoice(
    val document: Boolean? = null,
    /** The subject of a job, or empty for one that isn't here. */
    val job: String? = null,
    /** The pay day, or the last day of the year of a P60. */
    val date: LocalDate? = null,
)

/** The first day of the year that [date] is in, where years begin on the day of [start]. */
internal fun yearOfDay(
    date: LocalDate,
    start: LocalDate,
): LocalDate {
    val same = LocalDate(date.year, start.month, start.day)
    return if (same <= date) same else LocalDate(date.year - 1, start.month, start.day)
}

/** The one form of payslips and of the documents of a year. */
data class PayForm(
    val mode: FormMode,
    /** A document for a year, with totals alone. */
    val document: Boolean,
    val title: String,
    val subject: String,
    val employer: String,
    val employee: String,
    /** "Started from month 9, 31 December", or empty. */
    val from: String,
    val date: String,
    /** The month or the week, and which of the two. */
    val period: String,
    val weekly: Boolean,
    val yearStart: LocalDate,
    val asset: AssetName,
    val lines: List<FormLine>,
    val totals: List<FormTotal>,
    val taxCode: String,
    /** A payment that could be the net pay, and whether it is said to be. */
    val received: PossiblePayment?,
    val takeReceived: Boolean,
    /** The accounts of the job, to choose from for a line that is added. */
    val accounts: List<AccountName>,
    /** Days of the period that was missing, if the form was opened for one. */
    val missing: Pair<LocalDate, LocalDate>? = null,
    /** A job that there is nothing of: the person names it, and says when its years begin. */
    val job: NewJob? = null,
    /** Set where the form types a file that nothing read. */
    val fromFile: FromFile? = null,
) {
    private fun sum(vararg kinds: PayLineKind): BigDecimal =
        lines
            .filter { it.kind in kinds }
            .fold(BigDecimal.ZERO) { total, line -> total + (value(line.amount) ?: BigDecimal.ZERO) }

    val gross: BigDecimal get() = sum(PayLineKind.EARNING, PayLineKind.GIVEN_UP)
    val deductions: BigDecimal get() = sum(PayLineKind.DEDUCTION)

    /** Only ever worked out, never typed. */
    val net: BigDecimal get() = gross - deductions + sum(PayLineKind.REFUND, PayLineKind.NOT_PAY)

    /** "Everyday account received 2,344.00", and whether it is the net pay. */
    val receivedSays: String
        get() {
            val payment = received ?: return ""
            val off = payment.amount.value - net
            val amount = number(payment.amount.value, asset)
            val base = "${payment.account.name} received $amount"
            return if (off.compareTo(BigDecimal.ZERO) == 0) {
                "$base, which is the net pay."
            } else {
                val more = off > BigDecimal.ZERO
                "$base: ${number(if (more) off else -off, asset)} ${if (more) "more" else "less"} than the net pay."
            }
        }

    val receivedAgrees: Boolean get() = received != null && received.amount.value.compareTo(net) == 0

    private fun linesProblem(): String =
        when {
            lines.any { value(it.amount) == null } -> {
                "Type every amount, or remove its line"
            }

            lines.any { value(it.amount)?.compareTo(BigDecimal.ZERO) == 0 } -> {
                "An amount can't be zero. Remove its line"
            }

            lines.any { line -> line.kind == PayLineKind.ON_TOP && value(line.amount)?.let { it < BigDecimal.ZERO } == true } -> {
                "What the employer adds can't be negative"
            }

            lines.any { it.description.isBlank() && it.figure.isBlank() } -> {
                "Say what each line is"
            }

            // What a new job earns comes from its employer, whatever the name is in the end.
            lines.any { it.account.isBlank() && (job == null || it.kind in CHOSEN_ACCOUNT) } -> {
                "Say where each line goes"
            }

            else -> {
                ""
            }
        }

    /** What keeps the form from being saved, in words, or empty. */
    fun problem(today: LocalDate): String {
        val day = typedDate(date, today)
        val starts = job?.let { typedDate(it.yearStarts, today) }
        return when {
            job != null && employer.isBlank() -> "Type the employer"
            job != null && employee.isBlank() -> "Type the employee number"
            job != null && starts == null -> "Type the day that the year starts, such as 6 April"
            job != null && asset.symbol.isEmpty() -> "Choose what it was paid in"
            date.isBlank() || day == null -> "Type the pay day"
            dateProblem(date, today) != null -> dateProblem(date, today).orEmpty()
            period.isNotBlank() && period.trim().toIntOrNull() == null -> "The ${if (weekly) "week" else "month"} is a number"
            document && totals.all { it.amount.isBlank() } -> "Type at least one figure"
            !document && lines.isEmpty() -> "A payslip needs a line"
            linesProblem().isNotEmpty() -> linesProblem()
            totals.any { it.amount.isNotBlank() && value(it.amount) == null } -> "A total isn't an amount"
            !document && net <= BigDecimal.ZERO -> "The deductions are more than the pay"
            else -> ""
        }
    }

    /** The form with its job named, and its year the one of the pay day. */
    internal fun named(today: LocalDate): PayForm {
        val day = typedDate(date, today) ?: return this
        // A typed file says its day last, so the year follows it.
        val new = job ?: return if (fromFile == null) this else copy(yearStart = yearOfDay(day, yearStart))
        val starts = typedDate(new.yearStarts, today) ?: return this
        val from = employer.trim()
        return copy(
            subject = "$from #${employee.trim()}",
            yearStart = yearOfDay(day, starts),
            lines = lines.map { if (it.kind in CHOSEN_ACCOUNT) it else it.copy(account = from) },
            totals = totals.map { if (it.account.isEmpty()) it.copy(account = from) else it },
        )
    }

    /** Puts every total that was worked out into its field. */
    fun takingWouldBe(): PayForm =
        copy(totals = totals.map { total -> total.wouldBe?.let { total.copy(amount = number(it, asset)) } ?: total })

    fun withLine(kind: PayLineKind): PayForm {
        val account =
            when (kind) {
                PayLineKind.EARNING, PayLineKind.NOT_PAY -> {
                    lines.firstOrNull { it.kind == PayLineKind.EARNING }?.account ?: employer
                }

                else -> {
                    ""
                }
            }
        val figure = if (kind == PayLineKind.EARNING) "Gross pay" else ""
        val id = (lines.maxOfOrNull { it.id } ?: 0) + 1
        return copy(lines = lines + FormLine(id, kind, "", account, figure, ""))
    }

    companion object {
        /** The kinds of line whose account a person chooses. The others are the employer's. */
        private val CHOSEN_ACCOUNT = setOf(PayLineKind.DEDUCTION, PayLineKind.ON_TOP)

        internal fun value(text: String): BigDecimal? = (typedAmount(text, signed = true) as? TypedAmount.Amount)?.value
    }
}
