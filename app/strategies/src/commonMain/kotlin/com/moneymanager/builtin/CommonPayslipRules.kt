package com.moneymanager.builtin

import com.moneymanager.builtin.UkPayslipStrategies.AMOUNT
import com.moneymanager.builtin.UkPayslipStrategies.EMPLOYEE_NUMBER
import com.moneymanager.builtin.UkPayslipStrategies.EMPLOYER_NI_TO_DATE_LABEL
import com.moneymanager.builtin.UkPayslipStrategies.GROSS_PAY_LABEL
import com.moneymanager.builtin.UkPayslipStrategies.ITEM
import com.moneymanager.builtin.UkPayslipStrategies.YEAR_TO_DATE
import com.moneymanager.builtin.UkPayslipStrategies.lineKind
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.rules.CaptureTarget
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr

/**
 * The line rules for what most UK payslips print, whichever payroll printed them: the words that say a document is a
 * payslip, its pay date in the usual formats, a labelled employee number, the employer's legal name, the tax period,
 * an item table whose earnings and deductions each have a `This Period` and a `To Date` column, and the net pay printed
 * under its `Net Pay` heading. They add to [UkPayslipStrategies]'s own rules.
 */
internal object CommonPayslipRules {
    /** A line only a payslip prints: what selects the strategy for a payslip whatever its layout. */
    const val RECOGNISED = """(?i)\b(?:Pay ?slip|Payment Advice|Net Pay|Tax Period|Pay(?:ment)? Date|Payroll Date|Pay Day)\b"""

    /** The pay dates the date mapping reads, in the formats payslips print them (`24/10/14`, `5/1/24`, `28/06/2024`, `21DEC12`). */
    const val PAY_DATE_FORMATS = "dd/MM/yy|dd/MM/yyyy|d/M/yy|d/M/yyyy|ddMMMyy|ddMMMyyyy|d MMM yy|d MMM yyyy"

    // A date as payslips print it: numbers parted by slashes, or a day, an English month and a year.
    private const val ANY_PAY_DATE = """\d{1,2}/\d{1,2}/\d\d(?:\d\d)?|\d{1,2} ?[A-Za-z]{3,9} ?\d\d(?:\d\d)?"""

    // An amount, with a minus a payroll may print after it (`6848.83-`).
    private const val FIGURE = """\d[\d,]*\.\d\d"""
    private const val SIGNED_FIGURE = """$FIGURE-?"""

    // A zero printed without its unit (`.00`) is no amount to book, so it is only matched, never captured.
    private fun periodFigure(group: String) = """(?:\.\d\d|(?<$group>$FIGURE))"""

    // A total, which no item is called.
    private const val TOTAL = """(?i:Total\b|(?:Payments?|Deductions?|Earnings) +Total\b)"""

    // A label: a letter, then anything short of the two spaces that part a payslip's columns.
    private const val LABEL = """[A-Za-z](?:(?! {2}).)*?"""

    // The deductions a payroll may print alone on the line where an earning would be: the statutory ones and pensions.
    private const val DEDUCTION_LABEL =
        """(?=[A-Za-z])(?i:(?:(?! {2}).)*?\b(?:Tax|PAYE|N\.?I\.?C?|National Insurance|Student Loan|Postgraduate Loan|Pension|Pens?|AVC|Ret(?:irement)? Plan)(?!\w))(?:(?! {2}).)*?"""

    private val toDateColumns = Condition("toDateColumns", ConditionOp.EXISTS)
    private val inToDateItems =
        listOf(toDateColumns, Condition("totalsSeen", ConditionOp.MISSING), Condition("lineTaken", ConditionOp.MISSING))

    // The heading `Net Pay` stands over the amount: the first amount below it is the net pay. A layout that prints its
    // net pay under its label instead has rules of its own. A `Net Pay` among the running totals is theirs.
    private val underNetHeading =
        listOf(
            Condition("netHeading", ConditionOp.EXISTS),
            Condition("netSeen", ConditionOp.MISSING),
            Condition("processHeader", ConditionOp.MISSING),
        )

    private val negative = RuleAction.SetValue(AMOUNT, RuleValue.Template("-{$AMOUNT}"))

    // One item of a This Period / To Date table: the period's figure and the year to date, each signed by a leading or a
    // trailing minus, after any units and rate columns. An earning's line goes on with the label of the deduction beside
    // it, never another figure, so the last two figures before that are the period's and the year's. An item with a single
    // figure has nothing this period, as its year to date can't be less.
    private fun toDateItem(
        name: String,
        prefix: String,
        kind: PayslipLine,
        minus: Boolean,
        label: String = LABEL,
    ) = rule(
        RuleAction.Capture(
            PdfLineConfig.TEXT,
            "$prefix(?!$TOTAL)(?<item>$label) {2,}(?:[\\d.,]+ {2,}){0,2}?" +
                "(?<$AMOUNT>${if (minus) "" else "-?"}$FIGURE)${if (minus) "-" else ""} {2,}-?$SIGNED_FIGURE" +
                if (kind == PayslipLine.EARNING) "(?: {2,}[A-Za-z].*)?$" else "$",
            CaptureTarget.NEW_ROW,
        ),
        *listOfNotNull(if (minus) negative else null, lineKind(kind)).toTypedArray(),
        conditions = inToDateItems,
        name = name,
    )

    // The figures payslips print in a box of their own beside the employee's details, each for the period and the year
    // to date. They are booked once the net pay is, like an employer contribution printed below it.
    private fun boxFigure(
        label: String,
        group: String,
    ) = rule(
        RuleAction.Capture(
            PdfLineConfig.TEXT,
            "(?:^|.* {2,})(?i:$label) {2,}${periodFigure(group)} {2,}(?<${group}ToDate>$FIGURE)(?: {2,}.*)?$",
            CaptureTarget.DOCUMENT,
        ),
        name = "$label in the statutory box",
    )

    private fun fromBox(
        name: String,
        group: String,
        item: String,
        kind: PayslipLine,
    ) = rule(
        RuleAction.Capture(PdfLineConfig.TEXT, "^(?:[A-Za-z]+ {2,})?$FIGURE$", CaptureTarget.NEW_ROW),
        RuleAction.SetValue(ITEM, RuleValue.constant(item)),
        RuleAction.SetValue(AMOUNT, RuleValue.Read(ValueExpr.of(group))),
        lineKind(kind),
        conditions = underNetHeading + Condition(group, ConditionOp.MATCHES, "[1-9]"),
        name = name,
    )

    val rules: List<StrategyRule> =
        listOf(
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """(?:\b(?i:Pay(?:ment)? +(?:Day|Date)|Payroll +Date|Payment +Advice)|(?:^| {2})Date) *:? +(?<payDate>$ANY_PAY_DATE)\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Pay date",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """(?:\b(?i:Emp(?:loyee)?\.? *(?:No|Number|Ref)|Payroll +(?:No|Number))\.?|(?:^| {2})Number *:) *:? *$EMPLOYEE_NUMBER\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Labelled employee number",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^\W*(?<employer>[A-Z][\w&'.-]*(?: [\w&'.()-]+)*? (?i:Limited|Ltd\.?|LLP|PLC))(?: {2,}|$)""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Employer's legal name starting its line",
            ),
            // A payroll's own name for the employer, when it prints no legal one (`Pay Group  KBCI`).
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^\W*Pay +Group +(?:\d+ +)?(?<employer>[A-Za-z]\S*(?: \S+)*?)(?: {2,}|$)""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Pay group",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, """\bTax +Period *:? +0*(?<periodNumber>\d{1,2})\b""", CaptureTarget.DOCUMENT),
                name = "Tax period",
            ),
            // The heading of a table of earnings beside deductions: both columns are named on one line.
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^\W*(?i:Pay +Items?|Payments|Earnings)\b.*\b(?<itemsStarted>(?i:Deductions?))\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Item table",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^\W*(?i:Pay +Items?|Payments|Earnings)\b.*\bThis +Period\b.*\b(?<toDateColumns>To +Date)\b.*\b(?i:Deductions?)\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Item table with a year to date column",
            ),
            boxFigure("Taxable Pay", "boxTaxable"),
            boxFigure("Income Tax", "boxTax"),
            boxFigure("Employers? NIC?", "boxEmployerNi"),
            boxFigure("Employers? Pens(?:ion)?", "boxEmployerPension"),
            // A deduction starting its line: its earnings column is empty.
            toDateItem("Deduction starting its line, negative", "^", PayslipLine.DEDUCTION, minus = true, label = DEDUCTION_LABEL),
            toDateItem("Deduction starting its line", "^", PayslipLine.DEDUCTION, minus = false, label = DEDUCTION_LABEL),
            rule(RuleAction.SetValue("lineTaken", RuleValue.constant("yes")), conditions = listOf(Condition(AMOUNT, ConditionOp.EXISTS))),
            toDateItem("Earning, negative", "^", PayslipLine.EARNING, minus = true),
            toDateItem("Earning", "^", PayslipLine.EARNING, minus = false),
            toDateItem("Deduction beside an earning, negative", "^.*? {2,}", PayslipLine.DEDUCTION, minus = true),
            toDateItem("Deduction beside an earning", "^.*? {2,}", PayslipLine.DEDUCTION, minus = false),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^(?i:Payments? +Total) {2,}$SIGNED_FIGURE {2,}(?<$AMOUNT>$FIGURE)\b""",
                    CaptureTarget.NEW_ROW,
                ),
                RuleAction.SetValue(ITEM, RuleValue.constant("$YEAR_TO_DATE $GROSS_PAY_LABEL")),
                lineKind(PayslipLine.ACCUMULATED_GROSS),
                conditions = listOf(toDateColumns, Condition("totalsSeen", ConditionOp.MISSING)),
                name = "Year to date gross pay beside the total",
            ),
            // A payslip with no totals row ends its items where the year to date starts: at its own heading, or at the tax code
            // that heads the box of statutory details.
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^\W*(?<totalsSeen>Tax Code *:|(?:This +)?Period +(?:YTD|Year +To +Date)\b)""",
                    CaptureTarget.DOCUMENT,
                ),
                conditions = listOf(Condition("itemsStarted", ConditionOp.EXISTS)),
                name = "Items end at the year to date",
            ),
            rule(
                RuleAction
                    .Capture(PdfLineConfig.TEXT, """(?i)\bDeductions? +Total +(?<deductionsSeen>$FIGURE)\b""", CaptureTarget.DOCUMENT),
                name = "Deduction total",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, """(?i)\b(?<netHeading>Net ?P(?:ay)?)$""", CaptureTarget.DOCUMENT),
                conditions =
                    listOf(Condition("processHeader", ConditionOp.MISSING), Condition("accumulationsStarted", ConditionOp.MISSING)),
                name = "Net pay heading",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^(?:[A-Za-z]+ {2,})?(?<$AMOUNT>$FIGURE)$", CaptureTarget.NEW_ROW),
                RuleAction.SetValue(ITEM, RuleValue.constant("Net pay")),
                RuleAction.SetValue("lineTaken", RuleValue.constant("yes")),
                lineKind(PayslipLine.NET),
                conditions = underNetHeading,
                name = "Net pay under its heading",
            ),
            fromBox("Taxable pay from the statutory box", "boxTaxable", "Gross taxable", PayslipLine.GROSS_TAXABLE),
            fromBox("Employer NI from the statutory box", "boxEmployerNi", "Employer NI", PayslipLine.EMPLOYER_CONTRIBUTION),
            fromBox("Employer pension from the statutory box", "boxEmployerPension", "Employer Pension", PayslipLine.EMPLOYER_CONTRIBUTION),
            fromBox(
                "Year to date taxable pay from the statutory box",
                "boxTaxableToDate",
                "$YEAR_TO_DATE Taxable Pay",
                PayslipLine.ACCUMULATED_GROSS_TAXABLE,
            ),
            fromBox("Year to date tax from the statutory box", "boxTaxToDate", "$YEAR_TO_DATE Tax", PayslipLine.ACCUMULATED_DEDUCTION),
            fromBox(
                "Year to date employer NI from the statutory box",
                "boxEmployerNiToDate",
                "$YEAR_TO_DATE $EMPLOYER_NI_TO_DATE_LABEL",
                PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION,
            ),
            fromBox(
                "Year to date employer pension from the statutory box",
                "boxEmployerPensionToDate",
                "$YEAR_TO_DATE Employer Pension",
                PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION,
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^(?:[A-Za-z]+ {2,})?(?<netSeen>$FIGURE)$", CaptureTarget.DOCUMENT),
                conditions = underNetHeading,
                name = "Net pay under its heading seen",
            ),
        )
}
