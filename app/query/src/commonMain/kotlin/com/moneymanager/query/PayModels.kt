package com.moneymanager.query

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.accounts.AccountName
import com.moneymanager.domain.model.accounts.Amount
import com.moneymanager.domain.model.accounts.AssetName
import com.moneymanager.importer.MissingPayslip
import kotlinx.datetime.LocalDate

/** The figures that the payslip strategies give, which the pages treat in a way of their own. */
object PayFigures {
    const val GROSS = "Gross pay"
    const val TAXABLE = "Taxable pay"
    const val PENSION = "Pension"
    const val EMPLOYER_PENSION = "Employer pension"
    const val EMPLOYER_PREFIX = "Employer "

    /** What was given up, as in "Given up for Harbour Pension". It is part of the gross pay, and has this figure too. */
    const val GIVEN_UP_PREFIX = "Given up for "

    /** The order that they are shown in. Any other comes after them, by its name. */
    val ORDER = listOf(GROSS, TAXABLE, "Income tax", "National Insurance", PENSION, "Student loan", "Postgraduate loan")

    /** A figure that counts what the employer gives, which the ledger writes as what leaves it. */
    fun leavesEmployer(figure: String): Boolean = figure == GROSS || figure == TAXABLE
}

/** How a line of a payslip counts. */
enum class PayLineKind {
    EARNING,

    /** Paid back with the pay, such as expenses. */
    NOT_PAY,

    /** Given up for a pension, which takes it off the gross pay. */
    GIVEN_UP,

    /** A deduction that came back. */
    REFUND,
    DEDUCTION,

    /** Paid by the employer on top of the pay. */
    ON_TOP,
}

/** One line of a payslip, with its amount as the payslip prints it. */
data class PayLine(
    val kind: PayLineKind,
    val description: String,
    val amount: BigDecimal,
    /** Who received it, or who paid an earning. */
    val account: AccountName,
    /** What it counts towards, the one that it is named by first. */
    val figures: List<String>,
    /** The amount of the transaction that it is part of, and the line that says it, to show where it was read. */
    val leg: Long?,
    val line: Long,
) {
    val figure: String? get() = figures.firstOrNull()
}

/** What happened to the net pay. */
sealed interface NetPay {
    /** A statement says that it arrived. */
    data class Arrived(
        val account: AccountName,
        val date: LocalDate,
        /** The record of the statement, to say that it isn't the net pay. */
        val record: Long,
        val transaction: Long,
    ) : NetPay

    data object NotArrived : NetPay
}

/** What a list says of one payslip. */
data class PayslipSummary(
    val transaction: Long,
    val record: Long,
    val date: LocalDate,
    /** "Month 11" or "Week 12", and empty for a payslip that gives no period. */
    val period: String,
    val net: BigDecimal?,
    val gross: BigDecimal?,
    val asset: AssetName,
    val netPay: NetPay,
)

/** Something that isn't right, each counted once, where it is put right. */
sealed interface PayProblem {
    data object Missing : PayProblem

    /** The employer paid, and there is no payslip for it. */
    data class PaidNoPayslip(
        val amount: Amount,
    ) : PayProblem

    data object NotAtBank : PayProblem

    /** The bank received something else within a few days. [difference] is what it received more, or less if negative. */
    data class BankDiffers(
        val difference: Amount,
    ) : PayProblem

    /** The totals so far stop adding up at this payslip. */
    data class TotalsDiffer(
        val figure: String,
    ) : PayProblem

    data class NoTotals(
        val figure: String,
    ) : PayProblem

    /** The document for the year and the payslips don't agree. */
    data class TaxDiffers(
        val figures: List<String>,
    ) : PayProblem

    data class NoDocument(
        val name: String,
    ) : PayProblem

    data object Twice : PayProblem
}

/** A row of a year in the list. */
sealed interface PayRow {
    val date: LocalDate
    val problems: List<PayProblem>

    data class Payslip(
        val payslip: PayslipSummary,
        override val problems: List<PayProblem>,
    ) : PayRow {
        override val date: LocalDate get() = payslip.date
    }

    /** A missing payslip, with the payment that the employer made on its day, if there is one. */
    data class Missing(
        val missing: MissingPayslip,
        /** "month 10", or empty. */
        val period: String,
        val payment: PaidWithout?,
        override val problems: List<PayProblem>,
    ) : PayRow {
        override val date: LocalDate get() = missing.payDay
    }

    data class Unexplained(
        val payment: PaidWithout,
        override val problems: List<PayProblem>,
    ) : PayRow {
        override val date: LocalDate get() = payment.date
    }

    /** A document that states a whole year, such as a P60, or that one should be here. */
    data class Document(
        val name: String,
        /** Null if it should be here and isn't. */
        val record: Long?,
        override val date: LocalDate,
        override val problems: List<PayProblem>,
    ) : PayRow
}

/** A payment from an employer that no payslip explains. */
data class PaidWithout(
    val transaction: Long,
    val date: LocalDate,
    val account: AccountName,
    val amount: Amount,
)

data class PayYearSummary(
    val start: LocalDate,
    /** The year hasn't ended. */
    val soFar: Boolean,
    /** Newest first. */
    val rows: List<PayRow>,
) {
    val problems: Int get() = rows.sumOf { it.problems.size }
}

/** An employer and the employee number, such as "Acme Ltd, employee 7". */
data class PayJob(
    val subject: String,
    val employer: String,
    val employee: String,
    /** Who owns the accounts that it was paid into. */
    val owners: Set<Long>,
    /** Newest first. */
    val years: List<PayYearSummary>,
) {
    val problems: Int get() = years.sumOf { it.problems }
    val paidLast: LocalDate get() = years.firstNotNullOfOrNull { year -> year.rows.maxOfOrNull { it.date } } ?: LocalDate(1, 1, 1)
}

data class PensionSummary(
    val account: AccountName,
    val paidIn: List<Amount>,
)

data class PayOverview(
    /** The one paid last first. */
    val jobs: List<PayJob>,
    val pensions: List<PensionSummary>,
    /** Payslips that don't add up, so they aren't counted. */
    val unusable: List<UnusablePayslip>,
)

data class UnusablePayslip(
    val sourceId: Long,
    val description: String,
    val date: LocalDate,
)

/** A figure of the year so far as one payslip leaves it: what was before, what it adds, and what it prints. */
data class SoFar(
    val figure: String,
    val before: BigDecimal,
    val adds: BigDecimal,
    val expected: BigDecimal,
    val printed: BigDecimal?,
    /** The missing payslip that explains the difference. */
    val missing: MissingPayslip?,
) {
    val agrees: Boolean get() = printed == null || (printed - expected).abs() <= BigDecimal("0.01")
}

/** The page of one payslip. */
data class PayslipDetail(
    val subject: String,
    val employer: String,
    val employee: String,
    val summary: PayslipSummary,
    val lines: List<PayLine>,
    val deductions: BigDecimal,
    val soFar: List<SoFar>,
    /** The payslip before this one that is missing. */
    val missingBefore: MissingPayslip?,
    val problems: List<PayProblem>,
    val taxCode: String?,
    val source: PaySource,
)

/** Where the payslip came from. */
data class PaySource(
    val sourceId: Long,
    val name: String,
    /** A PDF's pages that the payslip was read from, or typed on, counted from 0. */
    val pages: List<Int>,
    /** The pages are what a person typed. */
    val typed: Boolean,
)

data class PossiblePayment(
    val record: Long,
    val transaction: Long,
    val date: LocalDate,
    val account: AccountName,
    val amount: Amount,
    /** It is the net pay to the penny, so it can be chosen. */
    val right: Boolean,
)

/** One figure of a year, as each document gives it. */
data class YearFigure(
    val figure: String,
    val payslips: BigDecimal?,
    /** What the last payslip prints so far. */
    val last: BigDecimal?,
    val document: BigDecimal?,
    val agrees: Boolean,
) {
    /** What the document has more than the payslips, where they don't agree. */
    val documentMore: BigDecimal? get() = if (agrees || document == null || payslips == null) null else document - payslips
}

/** One figure in one month of the year: as printed, and whether a difference begins or changes here. */
data class MonthCell(
    val printed: BigDecimal?,
    val off: BigDecimal?,
    val marked: Boolean,
)

sealed interface MonthRow {
    data class Payslip(
        val label: String,
        val date: LocalDate,
        val transaction: Long,
        val cells: Map<String, MonthCell>,
    ) : MonthRow

    /** [adds] is what the payslip should add, from the totals of its neighbours. */
    data class Missing(
        val label: String,
        val missing: MissingPayslip,
        val adds: Map<String, BigDecimal>,
    ) : MonthRow

    /** What was counted before the first payslip that we have. */
    data class Before(
        val label: String,
        val amounts: Map<String, BigDecimal>,
    ) : MonthRow
}

data class PayYearDetail(
    val subject: String,
    val employer: String,
    val employee: String,
    val start: LocalDate,
    val end: LocalDate,
    val soFar: Boolean,
    val asset: AssetName,
    val payslips: Int,
    val documentName: String?,
    val document: Long?,
    val taxCode: String?,
    val figures: List<YearFigure>,
    val months: List<MonthRow>,
)

/** What one side paid into a pension in one year. */
data class PensionYear(
    val start: LocalDate,
    val soFar: Boolean,
    val asset: AssetName,
    val you: BigDecimal,
    val beforeTax: BigDecimal,
    val employer: BigDecimal,
    val otherwise: BigDecimal,
    val payments: List<Long>,
) {
    val together: BigDecimal get() = you + beforeTax + employer + otherwise
}

data class PensionDetail(
    val account: AccountName,
    val accountId: Long,
    /** Newest first. */
    val years: List<PensionYear>,
)

/** A line of the form, as the payslip that it starts from has it. */
data class StartLine(
    val kind: PayLineKind,
    val description: String,
    val amount: BigDecimal,
    val account: AccountName,
    /** What it counts towards, the one that it is named by first. */
    val figures: List<String>,
)

/** A total that the form asks for, and what it would be. */
data class StartTotal(
    val figure: String,
    val account: AccountName,
    val wouldBe: BigDecimal?,
)

/** What filling in a payslip or a document starts from. */
data class PayStart(
    val subject: String,
    val employer: String,
    val employee: String,
    val date: LocalDate,
    /** The month or week of the period. */
    val month: Int?,
    val week: Int?,
    val yearStart: LocalDate,
    val asset: AssetName,
    /** The payslip that the lines were copied from. */
    val from: LocalDate?,
    val lines: List<StartLine>,
    val totals: List<StartTotal>,
    val taxCode: String?,
    /** What a statement says arrived from the employer around the pay day. */
    val received: PossiblePayment?,
)

/** What a transaction is, to Pay. */
sealed interface PayAt {
    data object Payslip : PayAt

    data class Document(
        val subject: String,
        val yearStart: LocalDate,
    ) : PayAt
}

/** Where an account is in Pay: a pension by what went into it, or an employer by its newest year. */
sealed interface PayOfAccount {
    data object Pension : PayOfAccount

    data class Employer(
        val subject: String,
        val yearStart: LocalDate,
    ) : PayOfAccount
}

/** What is on some pages of a file: the payslips by their transactions, and the documents of a year. */
data class PayOnPages(
    val payslips: List<Long>,
    val documents: List<PayAt.Document>,
)

/** A document of a year as it was read, to correct it. */
data class PayDocument(
    val record: Long,
    val sourceId: Long,
    val transaction: Long?,
    val pages: List<Int>,
    val name: String,
    val taxCode: String?,
    /** As printed, by figure. */
    val printed: Map<String, BigDecimal>,
    val accounts: Map<String, AccountName>,
    val asset: AssetName,
    val yearEnd: LocalDate,
)

/** What a form starts from where no job has a payslip to copy. */
data class PayBlank(
    val asset: AssetName?,
    val assets: List<AssetName>,
    val accounts: List<AccountName>,
)

/** What the document of a year starts from: each total as its payslips add it up. */
data class YearStartForm(
    val subject: String,
    val employer: String,
    val employee: String,
    val yearStart: LocalDate,
    val yearEnd: LocalDate,
    val asset: AssetName,
    val totals: List<StartTotal>,
    val taxCode: String?,
    /** What the job's document is called, such as "P60". */
    val name: String,
)

/** The file of a payslip. [records] is how many records it gave. */
class PayFile(
    val name: String,
    val bytes: ByteArray,
    val records: Long,
)
