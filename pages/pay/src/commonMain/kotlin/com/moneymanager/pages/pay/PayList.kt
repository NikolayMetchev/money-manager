package com.moneymanager.pages.pay

import com.moneymanager.core.queries.AccountKey
import com.moneymanager.core.queries.PayJob
import com.moneymanager.core.queries.PayOverview
import com.moneymanager.core.queries.PayRow
import com.moneymanager.core.queries.PayYearSummary
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.leftOutByPerson
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.dateText
import kotlinx.datetime.LocalDate

/** A row of the list: a payslip, a missing one, a payment or a document. */
data class PayItem(
    val date: String,
    /** What it is, such as "month 11" or "P60". */
    val name: String,
    val amount: Figure?,
    /** What isn't right, in words, and empty if it is. */
    val problem: String,
    /** Null for a document that should be here. */
    val ref: PageRef,
)

data class PayYearItems(
    val title: String,
    val key: String,
    val ref: PayYearRef,
    val problems: Int,
    val toCheck: List<PayItem>,
    val agreeing: List<PayItem>,
    /** The payslips and documents, newest first, those that agree among the rest. */
    val all: List<PayItem>,
)

data class PayJobItems(
    val title: String,
    val key: String,
    val problems: Int,
    val years: List<PayYearItems>,
)

data class PensionItem(
    val name: String,
    val amounts: List<Figure>,
    val ref: PensionRef,
)

data class PayList(
    val jobs: List<PayJobItems>,
    val pensions: List<PensionItem>,
    /** Words for the line above the jobs, or empty. */
    val unusable: String,
    val leftOut: List<String>,
    /** No pay at all, whoever's. */
    val empty: Boolean,
) {
    val problems: Int get() = jobs.sumOf { it.problems }
}

internal fun payList(
    overview: PayOverview,
    people: Set<Long>,
): PayList {
    val jobs = overview.jobs.filter { job -> people.isEmpty() || job.owners.any { it in people } }
    val ownerless = if (people.isEmpty()) 0 else overview.jobs.count { it.owners.isEmpty() }
    val others = overview.jobs.size - jobs.size - ownerless
    val unusable = overview.unusable.size
    return PayList(
        jobs.map { jobItems(it) },
        overview.pensions.map { pension ->
            val id = (pension.account.key as AccountKey.Linked).id
            PensionItem(pension.account.name, pension.paidIn.map { it.figure() }, PensionRef(id))
        },
        when (unusable) {
            0 -> ""
            1 -> "1 payslip couldn't be used"
            else -> "$unusable payslips couldn't be used"
        },
        leftOutByPerson(ownerless, others, "job"),
        overview.jobs.isEmpty() && unusable == 0,
    )
}

private fun jobItems(job: PayJob): PayJobItems =
    PayJobItems(
        jobName(job.employer, job.employee),
        job.subject,
        job.problems,
        job.years.map { yearItems(job, it) },
    )

private fun yearItems(
    job: PayJob,
    year: PayYearSummary,
): PayYearItems {
    val items = year.rows.map { payItem(job.subject, year.start, it) }
    return PayYearItems(
        yearName(year.start) + if (year.soFar) ", so far" else "",
        "${job.subject} ${year.start}",
        PayYearRef(job.subject, year.start),
        year.problems,
        items.filter { it.problem.isNotEmpty() },
        items.filter { it.problem.isEmpty() },
        items,
    )
}

private fun payItem(
    subject: String,
    year: LocalDate,
    row: PayRow,
): PayItem {
    val problem = row.problems.joinToString { problemWords(it) }
    val day = dateText(row.date, withYear = false)
    return when (row) {
        is PayRow.Payslip -> {
            val slip = row.payslip
            PayItem(day, slip.period, slip.net?.let { money(it, slip.asset) }, problem, PayslipRef(slip.transaction))
        }

        is PayRow.Missing -> {
            PayItem(day, row.period, row.payment?.amount?.figure(), problem, MissingPayRef(subject, row.missing.payDay))
        }

        is PayRow.Unexplained -> {
            PayItem(day, "", row.payment.amount.figure(), problem, PaidWithoutRef(subject, row.payment.transaction))
        }

        is PayRow.Document -> {
            val ref = if (row.record == null) FillYearRef(subject, year) else PayYearRef(subject, year)
            PayItem("", row.name, null, problem, ref)
        }
    }
}
