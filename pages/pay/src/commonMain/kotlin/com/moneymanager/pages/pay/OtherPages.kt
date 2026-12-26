package com.moneymanager.pages.pay

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.core.engine.MissingPayslip
import com.moneymanager.core.queries.MonthRow
import com.moneymanager.core.queries.PayRow
import com.moneymanager.core.queries.PayYearDetail
import com.moneymanager.core.queries.PensionDetail
import com.moneymanager.core.queries.PensionYear
import com.moneymanager.core.queries.YearFigure
import com.moneymanager.pages.parts.Figure
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.parts.dateText

/** The page of a payslip that is missing, or of a payment that none explains. */
data class MissingPage(
    val title: String,
    val facts: List<String>,
    val says: List<String>,
    /** The payment to open, if the employer made one. */
    val payment: Long?,
    val paymentSays: String,
    val fill: FillPayslipRef,
    /** What "There was none" is about, or null for a payment alone. */
    val missing: MissingPayslip?,
)

internal fun missingPage(
    employer: String,
    employee: String,
    subject: String,
    row: PayRow,
): MissingPage? {
    val job = jobName(employer, employee)
    return when (row) {
        is PayRow.Missing -> {
            val payment = row.payment
            MissingPage(
                "Missing payslip",
                listOf(job, row.period, "about ${dateText(row.missing.payDay)}").filter { it.isNotEmpty() },
                listOf("The payslips before and after it are here, and this one isn't."),
                payment?.transaction,
                payment
                    ?.let {
                        "${it.account.name} paid ${it.amount.figure()} on ${dateText(it.date, withYear = false)}"
                    }.orEmpty(),
                FillPayslipRef(subject, row.missing.payDay),
                row.missing,
            )
        }

        is PayRow.Unexplained -> {
            val payment = row.payment
            MissingPage(
                "Paid, and no payslip",
                listOf(job, dateText(payment.date)),
                listOf("${payment.account.name} paid ${payment.amount.figure()}, and no payslip explains it."),
                payment.transaction,
                "Open the payment",
                FillPayslipRef(subject, payment.date),
                null,
            )
        }

        is PayRow.Payslip, is PayRow.Document -> {
            null
        }
    }
}

/** One figure of a year, as each document gives it. */
data class YearFigureRow(
    val figure: String,
    val payslips: String,
    val last: String,
    val document: String,
    /** "Agrees", how much more the document has, or why nothing could be checked. */
    val says: String,
    val agrees: Boolean,
)

data class MonthCellText(
    val text: String,
    val marked: Boolean,
    /** How far off the printed total still is. */
    val off: String,
)

data class MonthLine(
    val label: String,
    val date: String,
    val cells: List<MonthCellText>,
    val transaction: Long?,
    /** For a payslip that is missing. */
    val fill: FillPayslipRef?,
)

data class YearPage(
    val title: String,
    val facts: List<String>,
    val verdict: String,
    val standing: Standing,
    val payslips: Int,
    val payslipsHeading: String,
    val documentName: String,
    val figures: List<YearFigureRow>,
    val monthFigures: List<String>,
    val months: List<MonthLine>,
    /** A month differs, so the table is open. */
    val monthsOpen: Boolean,
    val fill: FillYearRef?,
    val documentRecord: Long?,
    /** The document can be corrected: beside its PDF, or what was typed of it. */
    val correctable: Boolean,
    /** It was typed on a page of its PDF. */
    val typedOnPage: Boolean,
)

internal fun yearPage(
    detail: PayYearDetail,
    correctable: Boolean,
    typedOnPage: Boolean,
): YearPage {
    val asset = detail.asset
    val name = detail.documentName ?: "P60"

    fun text(value: BigDecimal?) = value?.let { number(it, asset) } ?: "–"

    val rows =
        detail.figures.map { figure ->
            YearFigureRow(
                figure.figure,
                text(figure.payslips),
                text(figure.last),
                text(figure.document),
                figureSays(figure, name, detail),
                figure.agrees,
            )
        }
    val wrong = detail.figures.filterNot { it.agrees }
    val verdict =
        when {
            detail.payslips == 0 -> {
                "There are no payslips to check this against"
            }

            wrong.isNotEmpty() -> {
                "${listed(wrong.map { it.figure })} ${differs(wrong.size)}. Everything else agrees."
            }

            detail.document == null && detail.figures.all { it.last == null } -> {
                "The payslips print no totals so far. There is no $name."
            }

            detail.document == null -> {
                "The payslips agree with their running totals. There is no $name."
            }

            else -> {
                "Everything agrees."
            }
        }
    val monthFigures =
        detail.months
            .flatMap {
                when (it) {
                    is MonthRow.Payslip -> it.cells.keys
                    is MonthRow.Missing -> it.adds.keys
                    is MonthRow.Before -> it.amounts.keys
                }
            }.distinct()
    val lines =
        detail.months.map { month ->
            when (month) {
                is MonthRow.Payslip -> {
                    MonthLine(
                        month.label.ifEmpty { dateText(month.date, withYear = false) },
                        dateText(month.date, withYear = false),
                        monthFigures.map { figure ->
                            val cell = month.cells[figure]
                            MonthCellText(
                                text(cell?.printed),
                                cell?.marked == true,
                                cell?.off?.let { "${if (it > BigDecimal.ZERO) "+" else ""}${number(it, asset)}" }.orEmpty(),
                            )
                        },
                        month.transaction,
                        null,
                    )
                }

                is MonthRow.Missing -> {
                    MonthLine(
                        month.label,
                        "Missing",
                        monthFigures.map { figure ->
                            MonthCellText(month.adds[figure]?.let { "+ ${number(it, asset)}" } ?: "–", false, "")
                        },
                        null,
                        FillPayslipRef(detail.subject, month.missing.payDay),
                    )
                }

                is MonthRow.Before -> {
                    MonthLine(
                        month.label,
                        "",
                        monthFigures.map { MonthCellText(text(month.amounts[it]), false, "") },
                        null,
                        null,
                    )
                }
            }
        }
    return YearPage(
        jobName(detail.employer, detail.employee),
        listOfNotNull(
            yearName(detail.start) + if (detail.soFar) ", so far" else "",
            "${dateText(detail.start)} – ${dateText(detail.end)}",
            detail.taxCode?.let { "tax code $it" },
        ),
        verdict,
        when {
            wrong.isNotEmpty() -> Standing.DIFFERS
            detail.payslips == 0 -> Standing.NOT_CHECKED
            else -> Standing.AGREES
        },
        detail.payslips,
        if (detail.payslips == 1) "1 payslip" else "${detail.payslips} payslips",
        name,
        rows,
        monthFigures,
        lines.takeIf { monthFigures.isNotEmpty() }.orEmpty(),
        lines.any { line -> line.fill != null || line.cells.any { it.marked } },
        if (detail.document == null) FillYearRef(detail.subject, detail.start) else null,
        detail.document,
        correctable,
        typedOnPage,
    )
}

/** What the payslips that are missing would add to [figure], which explains that much of a difference. */
private fun explained(
    figure: String,
    detail: PayYearDetail,
): Pair<List<String>, BigDecimal>? {
    val holes = detail.months.filterIsInstance<MonthRow.Missing>().filter { figure in it.adds }
    if (holes.isEmpty()) return null
    return holes.map { it.label } to holes.fold(BigDecimal.ZERO) { sum, hole -> sum + hole.adds.getValue(figure) }
}

private fun listed(names: List<String>): String =
    if (names.size == 1) names.single() else "${names.dropLast(1).joinToString()} and ${names.last()}"

private fun figureSays(
    figure: YearFigure,
    name: String,
    detail: PayYearDetail,
): String {
    val more = figure.documentMore
    return when {
        // Nothing to hold it against isn't agreement.
        listOfNotNull(figure.payslips, figure.last, figure.document).size < 2 -> {
            if (detail.document != null && figure.document == null) "Not on the $name" else "Not checked"
        }

        figure.agrees -> {
            "Agrees"
        }

        more != null -> {
            val amount = number(if (more > BigDecimal.ZERO) more else -more, detail.asset)
            val says = "$name has $amount ${if (more > BigDecimal.ZERO) "more" else "less"}"
            val missing = explained(figure.figure, detail)
            if (missing == null || more <= BigDecimal.ZERO) {
                says
            } else {
                val [labels, adds] = missing
                "$says. The missing ${listed(labels)} would explain ${number(adds, detail.asset)} of it"
            }
        }

        else -> {
            "Differs"
        }
    }
}

data class PensionYearRow(
    val year: String,
    val amounts: List<String>,
    val together: String,
)

data class PensionPage(
    val title: String,
    val paidIn: List<Figure>,
    /** Those of "You", "Before tax", "Employer" and "Otherwise" that have something in them. */
    val columns: List<String>,
    val years: List<PensionYearRow>,
    val totals: List<String>,
    val worth: List<String>,
    val account: Long,
)

private val COLUMNS = listOf("You", "Before tax", "Employer", "Otherwise")

internal fun pensionPage(
    detail: PensionDetail,
    worth: List<String>,
): PensionPage {
    fun values(year: PensionYear) = listOf(year.you, year.beforeTax, year.employer, year.otherwise)

    val used = COLUMNS.indices.filter { column -> detail.years.any { values(it)[column].compareTo(BigDecimal.ZERO) != 0 } }
    val assets = detail.years.map { it.asset }.distinctBy { it.key }

    fun sum(amounts: List<BigDecimal>) = amounts.fold(BigDecimal.ZERO) { total, next -> total + next }

    val paidIn = assets.map { asset -> money(sum(detail.years.filter { it.asset.key == asset.key }.map { it.together }), asset) }
    // Amounts in two assets are never added up, so the totals are of the first alone.
    val first = assets.firstOrNull()
    val inFirst = detail.years.filter { it.asset.key == first?.key }
    return PensionPage(
        detail.account.name,
        paidIn,
        used.map { COLUMNS[it] },
        detail.years.map { year ->
            PensionYearRow(
                yearName(year.start) + if (year.soFar) ", so far" else "",
                used.map { number(values(year)[it], year.asset) },
                number(year.together, year.asset),
            )
        },
        if (first == null) {
            emptyList()
        } else {
            used.map { column -> number(sum(inFirst.map { values(it)[column] }), first) } +
                number(sum(inFirst.map { it.together }), first)
        },
        worth,
        detail.accountId,
    )
}

private fun differs(number: Int): String = if (number == 1) "differs" else "differ"
