package com.moneymanager.builtin

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.StatementDefaults.QIF_STATEMENT_RECONCILE_WINDOW_SECONDS
import com.moneymanager.builtin.StatementDefaults.STATEMENT_PLACEHOLDER_WINDOW
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedCurrencyMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedTimezoneMapping
import com.moneymanager.domain.model.csvstrategy.LegAssembly
import com.moneymanager.domain.model.csvstrategy.LegGroupRule
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.CaptureTarget
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.LegRole
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.SettlementWindow
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlin.math.abs
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** The built-in UK payslip strategy. */
object UkPayslipStrategies {
    private val ukPayslipStrategyId: Uuid = Uuid.parse("00000000-0000-0000-0000-00000000001d")

    /** The column the line rules put each row's [PayslipLine] in. */
    const val LINE_KIND: String = "lineKind"

    /** The column holding each row's item: the payslip's own label (`Salary`, `Tax (Code 1257L)`), or the total it is. */
    const val ITEM: String = "item"

    /** The column holding each row's amount, signed as the payslip prints it. */
    const val AMOUNT: String = "amount"

    private const val GROUP = "payslip"

    // An employment: its employer and employee number, so two jobs at one employer keep their own payroll accounts.
    private const val EMPLOYMENT = "employment"
    internal const val MONEY = """-?[\d,]+\.\d\d"""

    // An employee number, without the zeros a payroll pads it with on one document and not another (`0001390`, `1390`): every
    // payslip and P60 capture of it reads it so, or one employment would become two.
    internal const val EMPLOYEE_NUMBER = """0*(?<employeeNumber>\d+)"""
    internal const val POSITIVE_MONEY = """[\d,]+\.\d\d"""

    // ADP prints `Pay Day 28/06/2024`; BlueCove's payroll prints `Payroll Date:  25/03/2019`.
    private const val PAY_DAY = """\b(?:Pay +Day|Payroll +Date *:?) +"""
    internal const val PAY_DATE = """\d{2}/\d{2}/\d{4}"""

    // The deductions HMRC collects through the payroll.
    private const val STATUTORY = """Tax\b|PAYE\b|NI\b|NIC\b|National Insurance|Student Loan|Postgraduate Loan"""

    // What is paid to HMRC, however a payroll spells it (`TAX`, `N.I.`, `NIAEE`: National Insurance, category A, employee).
    private const val HMRC_LABEL = """(?i)^(?:$STATUTORY|Income Tax\b|N\.?I\.?C?(?!\w)|NI[A-Z]?EE\b)"""

    // A salary sacrifice into a pension (`SS-Royal London Employee`, `Salary Exchange - Royal London`), naming the provider.
    private const val SACRIFICE_LABEL =
        """^(?:SS-|Salary (?:Exchange|Sacrifice)\s*-\s*)(?<provider>.+?)(?:\s+Employee)?$"""

    // A salary sacrifice that names no provider (BlueCove's `Salary Sacrifice`), paid into the one pension its payslip has.
    private const val SACRIFICE_PLAIN_LABEL = """^Salary (?:Exchange|Sacrifice)$"""
    private const val PLAIN_PENSION = "Pension"

    // Why the taxable pay is excluded: it only restates the pay and its benefits, which are booked on their own lines.
    private const val GROSS_TAXABLE_EXCLUSION_REASON = "gross taxable pay"

    // Why the accumulated taxable pay is excluded: it is a running total of pay booked on earlier payslips.
    private const val ACCUMULATED_EXCLUSION_REASON = "year to date"
    internal const val YEAR_TO_DATE = "Year to date"

    // BlueCove calls the pay HMRC taxes `Gross Taxable`, ADP `Taxable Pay`: one thing.
    private const val TAXABLE_LABEL = """(?:Gross Taxable|Taxable Pay)"""

    // Marks a salary sacrifice row (see [SACRIFICE_LABEL]).
    private const val SACRIFICE = "pensionSacrifice"

    // What a deduction standing alone on its line is called. Such a line has lost the spaces that placed it in the
    // deductions column, so only its label says it isn't an earning: tax, National Insurance and loan repayments,
    // which the employer pays to HMRC, and pension or retirement plan contributions. A label never spans the two or more spaces between
    // columns, or an earning beside a pension deduction would read as one deduction.
    private const val IN_LABEL = "(?:(?! {2}).)"
    private const val DEDUCTION_LABEL =
        """(?:$STATUTORY|$IN_LABEL*\bPension\b|$IN_LABEL*\bAVC\b|$IN_LABEL*\b(?i:Ret(?:irement)? Plan)\b)"""

    // A benefit the employer pays for (`AXA Medical Benefit`) is printed among the earnings, but the total payments never
    // count it: it is no part of the gross pay. The employer pays it to the provider, so it is booked like an employer's
    // pension contribution, from the employer to an account named for it, and never through the payroll.
    private const val BENEFIT_NAME = """$IN_LABEL*\bBenefit"""
    private const val BENEFIT_LABEL = "^$BENEFIT_NAME$"

    // Expenses paid back with the salary (`General Expenses`, `Staff Entertaining`): among the earnings, but no pay.
    private const val REIMBURSEMENT_LABEL = """(?i)\b(?:Expenses?|Entertaining|Reimbursements?)\b"""

    // What the employer pays in on top of the pay (an employer pension contribution), printed alone on its line below
    // the totals: the year to date shares its line with other columns, so only a line that starts with the label is the
    // period's own. The employer's National Insurance is printed the same way, under the plain name `NI (Category A)`.
    private const val EMPLOYER_LABEL =
        """(?:ER-$IN_LABEL+?|Employers?\b(?!')$IN_LABEL*?\bPension\b$IN_LABEL*?|Employer (?:NI|National Insurance)\b$IN_LABEL*?)"""

    // The employer's National Insurance, printed beside the employer's contributions as the plain `NI (Category A)`; it is
    // booked as `Employer NI (Category A)`, so it isn't taken for the employee's own deduction of that name.
    private const val EMPLOYER_NI_LABEL = """^Employer (?:NI|National Insurance)\b"""

    // The employer's contribution to NEST goes where the employee's own does (its deduction is named for the payslip's label).
    private const val EMPLOYER_NEST_LABEL = """^(?:ER-)?Employers? NEST Pension$"""
    private const val EMPLOYER_PROVIDER_LABEL = """^ER-(?<provider>.+?)\s+Employer$"""
    private const val EMPLOYER_PENSION_LABEL = """^Employer Pension\s*-\s*(?<provider>.+)$"""
    private const val EMPLOYER_PLAIN_PENSION_LABEL = """^Employer Pension\s*-?$"""

    // The net pay row comes first (its bank-observed transaction is kept by row position when a payslip is restaged), so
    // an employer contribution is only read once the net pay line has been seen.
    private val afterNetPay = listOf(Condition("totalsSeen", ConditionOp.EXISTS), Condition("netSeen", ConditionOp.EXISTS))

    private val netPayUnderDeductions =
        listOf(
            Condition("totalsSeen", ConditionOp.EXISTS),
            Condition("deductionsSeen", ConditionOp.EXISTS),
            Condition("netSeen", ConditionOp.MISSING),
        )

    internal fun lineKind(kind: PayslipLine) = RuleAction.SetValue(LINE_KIND, RuleValue.constant(kind.value))

    // The label of the total a payslip prints for its gross pay.
    private const val GROSS_TOTAL = "^(?i:Total +(?:Earnings|Payments)|Payments? +Total)"

    // Marks a payslip that prints its gross pay as a total of its own. Such a total funds the payroll and its earnings
    // are only a breakdown of it; a payslip without one funds the payroll with its earnings themselves.
    internal const val GROSS_TOTAL_SEEN = "grossTotalSeen"

    /** Records, for every row of the document, that a line starting with [label] prints the gross pay's total. */
    internal fun grossTotalSeen(
        label: String,
        conditions: List<Condition>,
    ) = rule(
        RuleAction.Capture(PdfLineConfig.TEXT, "(?<$GROSS_TOTAL_SEEN>$label) +$MONEY\\b", CaptureTarget.DOCUMENT),
        conditions = conditions,
        name = "Prints a gross total",
    )

    // A table with a year to date column is read by [CommonPayslipRules].
    private val inItems =
        listOf(
            Condition("itemsStarted", ConditionOp.EXISTS),
            Condition("totalsSeen", ConditionOp.MISSING),
            Condition("toDateColumns", ConditionOp.MISSING),
        )

    private val ACCUMULATED_LINES = PayslipLine.entries.filter { it.accumulation }.toTypedArray()

    private fun isKind(vararg kinds: PayslipLine) = Condition(LINE_KIND, ConditionOp.IN, kinds.joinToString(",") { it.value })

    // The running totals: the year to date a payslip prints below its totals (ADP's `Running Totals`, BlueCove's `Summary
    // To-date`). Every figure is a row of its own, excluded, so nothing is counted twice. ADP prints the year to date twice
    // (its own, then `This Employment`), so only what comes before the second copy counts, but for what is printed once
    // after it (the National Insurance paid).
    private const val ACCUMULATED_ITEM = "accumulatedItem"
    internal const val GROSS_PAY_LABEL = "Gross Pay"
    private const val TAX_LABEL = """(?:Tax|PAYE Tax|NIC|Student Loan|Postgraduate Loan)"""
    internal const val EMPLOYEE_NI_LABEL = "Employee's NI"
    internal const val EMPLOYER_NI_TO_DATE_LABEL = "Employer's NI"

    // A salary sacrifice's year to date is printed among the employer's contributions, beside another figure.
    private const val SACRIFICE_TO_DATE_LABEL = """(?:SS-|Salary (?:Exchange|Sacrifice)\s*-\s*)$IN_LABEL+?"""
    private val accumulationsStarted = Condition("accumulationsStarted", ConditionOp.EXISTS)
    private val inAccumulations =
        listOf(Condition("totalsSeen", ConditionOp.EXISTS), accumulationsStarted, Condition("accumulationsEnded", ConditionOp.MISSING))

    private fun accumulation(
        name: String,
        pattern: String,
        kind: PayslipLine,
        conditions: List<Condition> = inAccumulations,
    ) = rule(
        RuleAction.Capture(PdfLineConfig.TEXT, pattern, CaptureTarget.NEW_ROW),
        RuleAction.SetValue(ITEM, RuleValue.Template("$YEAR_TO_DATE {$ACCUMULATED_ITEM}")),
        lineKind(kind),
        conditions = conditions,
        name = name,
    )

    // A figure that starts its line, whatever else is printed beside it.
    private fun accumulationAtLineStart(
        label: String,
        kind: PayslipLine,
        conditions: List<Condition> = inAccumulations,
    ) = accumulation(
        "Year to date $label",
        "^(?<$ACCUMULATED_ITEM>$label\\b$IN_LABEL*?) {2,}(?<amount>$MONEY)(?: {2,}.*)?$",
        kind,
        conditions,
    )

    // A figure printed beside another (the employer's pension contribution beside the gross pay).
    private fun accumulationBesideAnother(
        label: String,
        kind: PayslipLine,
    ) = accumulation(
        "Year to date $label beside another figure",
        "^.*? {2,}(?<$ACCUMULATED_ITEM>$label) {2,}(?<amount>$POSITIVE_MONEY)(?: {2,}.*)?$",
        kind,
    )

    private val accumulationRules: Array<StrategyRule> =
        listOf(
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<accumulationsStarted>Running Totals|Tax Year to Date|Summary To-date)\\b",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Running totals start",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<accumulationsEnded>B/forward|This Employment|Previous Employment)\\b",
                    CaptureTarget.DOCUMENT,
                ),
                conditions = listOf(accumulationsStarted),
                name = "Running totals end",
            ),
            accumulationAtLineStart(GROSS_PAY_LABEL, PayslipLine.ACCUMULATED_GROSS),
            accumulationAtLineStart(TAXABLE_LABEL, PayslipLine.ACCUMULATED_GROSS_TAXABLE),
            accumulationAtLineStart(TAX_LABEL, PayslipLine.ACCUMULATED_DEDUCTION),
            accumulationBesideAnother(EMPLOYER_LABEL, PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION),
            accumulationBesideAnother(SACRIFICE_TO_DATE_LABEL, PayslipLine.ACCUMULATED_DEDUCTION),
            // The National Insurance paid is printed once, below the second copy of the year to date.
            accumulationAtLineStart(
                EMPLOYEE_NI_LABEL,
                PayslipLine.ACCUMULATED_DEDUCTION,
                listOf(Condition("totalsSeen", ConditionOp.EXISTS), accumulationsStarted),
            ),
            accumulationAtLineStart(
                EMPLOYER_NI_TO_DATE_LABEL,
                PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION,
                listOf(Condition("totalsSeen", ConditionOp.EXISTS), accumulationsStarted),
            ),
        ).toTypedArray()

    private val lineRules: List<StrategyRule> =
        listOf(
            *CommonPayslipRules.rules.toTypedArray(),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^$EMPLOYEE_NUMBER {2,}.*$PAY_DAY$PAY_DATE\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Employee number",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^$EMPLOYEE_NUMBER {2,}(?:Mr|Mrs|Ms|Miss|Dr)\. +\S""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Employee number beside the employee name",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^(?<employer>\S.*?) {2,}Tax +(?<periodKind>Week|Month) +(?<periodNumber>\d+)\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Employer and tax period",
            ),
            // BlueCove prints the period on the line below the employee, as `Month No : 5`.
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^(?<periodKind>Month|Week) No *: *(?<periodNumber>\d+)\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Tax period",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """\bRate\b.*\bAmount\b.*\b(?<itemsStarted>Deductions)\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Items start",
            ),
            grossTotalSeen(GROSS_TOTAL, conditions = listOf(Condition("totalsSeen", ConditionOp.MISSING))),
            rule(
                RuleAction
                    .Capture(
                        PdfLineConfig.TEXT,
                        "$GROSS_TOTAL +(?<amount>$MONEY)\\b",
                        CaptureTarget.NEW_ROW,
                    ),
                RuleAction.SetValue(ITEM, RuleValue.constant("Gross pay")),
                lineKind(PayslipLine.GROSS),
                RuleAction.SetValue("lineTaken", RuleValue.constant("yes")),
                conditions = listOf(Condition("totalsSeen", ConditionOp.MISSING)),
                name = "Gross pay",
            ),
            // BlueCove prints the pay HMRC taxes among its items. It is no item of the pay, so it is a line of its own.
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^$TAXABLE_LABEL {2,}(?<amount>$MONEY)$", CaptureTarget.NEW_ROW),
                RuleAction.SetValue(ITEM, RuleValue.constant("Gross taxable")),
                lineKind(PayslipLine.GROSS_TAXABLE),
                RuleAction.SetValue("lineTaken", RuleValue.constant("yes")),
                conditions = inItems,
                name = "Gross taxable",
            ),
            // A deduction alone on its line (its earnings column is empty). It marks the line, so the earnings rule
            // below leaves it alone. A negative amount is a salary sacrifice, which payslips print as an earning.
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?:$IN_LABEL+ {2,})?(?<item>$DEDUCTION_LABEL$IN_LABEL*?) {2,}(?<amount>$POSITIVE_MONEY)$",
                    CaptureTarget.NEW_ROW,
                ),
                lineKind(PayslipLine.DEDUCTION),
                RuleAction.SetValue("lineTaken", RuleValue.constant("yes")),
                conditions = inItems,
                name = "Deduction alone on its line",
            ),
            // A tax, National Insurance or loan refund alone on its line: a deduction going back the other way, where any
            // other negative amount is a salary sacrifice, an earning.
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?:$IN_LABEL+ {2,})?(?<item>(?:$STATUTORY)$IN_LABEL*?) {2,}(?<amount>-$POSITIVE_MONEY)$",
                    CaptureTarget.NEW_ROW,
                ),
                lineKind(PayslipLine.DEDUCTION),
                RuleAction.SetValue("lineTaken", RuleValue.constant("yes")),
                conditions = inItems,
                name = "Refund alone on its line",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<item>[A-Za-z].*?) {2,}" +
                        // Percentile prints a units column before the rate (`1.00  3000.0000  3000.00`): units only count as
                        // such when a rate follows, or the amount alone would be read as units.
                        """(?:(?<units>[\d,]+\.\d\d) {2,}(?=[\d,]+\.\d{3,4} {2,}))?""" +
                        """(?:(?<rate>[\d,]+\.\d{3,4}) {2,})?(?<amount>$MONEY)(?: {2,}.*)?$""",
                    CaptureTarget.NEW_ROW,
                ),
                lineKind(PayslipLine.EARNING),
                conditions = inItems + Condition("lineTaken", ConditionOp.MISSING),
                name = "Earning",
            ),
            // BlueCove prints an earning's label beside a deduction and its amount on the line below.
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<item>[A-Za-z]$IN_LABEL*) {2,}(?:$DEDUCTION_LABEL$IN_LABEL*?) {2,}$MONEY$",
                    CaptureTarget.NEW_ROW,
                ),
                lineKind(PayslipLine.EARNING),
                conditions = inItems,
                name = "Earning whose amount is on the next line",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^(?<amount>$MONEY)$", CaptureTarget.ROW),
                conditions = inItems + Condition("lineTaken", ConditionOp.MISSING),
                name = "Amount on a line of its own",
            ),
            // An employer contribution printed beside an earning is booked after the net pay, like one printed below it.
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^.*?$MONEY {2,}(?<employerItem>$EMPLOYER_LABEL) {2,}(?<employerAmount>$POSITIVE_MONEY)$",
                    CaptureTarget.DOCUMENT,
                ),
                conditions = inItems,
                name = "Employer contribution beside an earning",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^.*?$MONEY {2,}(?<item>(?!Employers?\\b|ER-)[A-Za-z].*?) {2,}(?<amount>$MONEY)$",
                    CaptureTarget.NEW_ROW,
                ),
                lineKind(PayslipLine.DEDUCTION),
                conditions = inItems + Condition("lineTaken", ConditionOp.MISSING),
                name = "Deduction beside an earning",
            ),
            *ProcessDateLayoutRules.rules.toTypedArray(),
            *accumulationRules,
            // Everything below the totals is the year to date.
            rule(
                RuleAction
                    .Capture(
                        PdfLineConfig.TEXT,
                        "^(?i:Total +(?:Earnings|Payments)|Payments? +Total) +(?<totalsSeen>$MONEY)\\b",
                        CaptureTarget.DOCUMENT,
                    ),
                name = "Totals",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^Total +Deductions +(?<deductionsSeen>$MONEY)$", CaptureTarget.DOCUMENT),
                name = "Total deductions",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^Amount Paid {2,}(?<amount>$MONEY)$", CaptureTarget.NEW_ROW),
                RuleAction.SetValue(ITEM, RuleValue.constant("Net pay")),
                lineKind(PayslipLine.NET),
                conditions = listOf(Condition("totalsSeen", ConditionOp.EXISTS), Condition("netSeen", ConditionOp.MISSING)),
                name = "Net pay",
            ),
            // BlueCove prints the net pay under its total deductions, and has no `Amount Paid`. ADP's year to date also has
            // a `Net Pay` line, which is not this payslip's, so only a payslip with such a total deductions line reads it.
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^Net Pay {2,}(?<amount>$MONEY)$", CaptureTarget.NEW_ROW),
                RuleAction.SetValue(ITEM, RuleValue.constant("Net pay")),
                lineKind(PayslipLine.NET),
                conditions = netPayUnderDeductions,
                name = "Net pay under the total deductions",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^Net Pay {2,}$MONEY$", CaptureTarget.NEW_ROW),
                RuleAction.SetValue(ITEM, RuleValue.Read(ValueExpr.of("employerItem"))),
                RuleAction.SetValue(AMOUNT, RuleValue.Read(ValueExpr.of("employerAmount"))),
                lineKind(PayslipLine.EMPLOYER_CONTRIBUTION),
                conditions =
                    netPayUnderDeductions + Condition("employerAmount", ConditionOp.EXISTS),
                name = "Employer contribution printed among the items",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<item>$EMPLOYER_LABEL|$BENEFIT_NAME) {2,}(?<amount>$POSITIVE_MONEY)$",
                    CaptureTarget.NEW_ROW,
                ),
                lineKind(PayslipLine.EMPLOYER_CONTRIBUTION),
                conditions = afterNetPay,
                name = "Employer contribution",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<employerNi>(?:NI|National Insurance)\\b$IN_LABEL*?) {2,}(?<amount>$POSITIVE_MONEY)$",
                    CaptureTarget.NEW_ROW,
                ),
                RuleAction.SetValue(ITEM, RuleValue.Template("Employer {employerNi}")),
                lineKind(PayslipLine.EMPLOYER_CONTRIBUTION),
                conditions = afterNetPay,
                name = "Employer National Insurance",
            ),
            // The amount paid is printed twice.
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^Amount Paid {2,}(?<netSeen>$MONEY)$", CaptureTarget.DOCUMENT),
                name = "Net pay seen",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^Net Pay {2,}(?<netSeen>$MONEY)$", CaptureTarget.DOCUMENT),
                conditions = listOf(Condition("deductionsSeen", ConditionOp.EXISTS)),
                name = "Net pay under the total deductions seen",
            ),
        )

    /** One line of a payslip a person fills in: its label and amount, signed as a payslip prints it. */
    data class ManualItem(
        val label: String,
        val amount: BigDecimal,
    )

    /**
     * A payslip a person fills in (the Payslips tab offers one for each period missing between two payslips), in the
     * terms its rows are booked from.
     */
    data class ManualPayslip(
        val employer: String,
        val employeeNumber: String,
        val payDate: LocalDate,
        val periodKind: String,
        val periodNumber: Int,
        val earnings: List<ManualItem>,
        val deductions: List<ManualItem>,
        /** What the employer pays into a pension on top, kept as printed so an edit never drops it. */
        val employerContributions: List<ManualItem> = emptyList(),
        /** The taxable pay this payslip prints itself (BlueCove's `Gross Taxable`), if it does. */
        val grossTaxable: BigDecimal? = null,
        /** The running totals (the tax year to date) it prints, each as its label and amount; see [accumulationLabelReadable]. */
        val accumulations: List<ManualItem> = emptyList(),
    ) {
        val gross: BigDecimal get() = earnings.fold(BigDecimal.ZERO) { total, item -> total + item.amount }
        val net: BigDecimal get() = deductions.fold(gross) { total, item -> total - item.amount }
    }

    /**
     * Whether the line rules read [label] back as one item: it starts with a letter and never holds the two spaces that
     * part a payslip's columns.
     */
    fun readableLabel(label: String): Boolean = label.firstOrNull()?.isLetter() == true && "  " !in label

    /** Whether the line rules read [label] back as an employer contribution (`ER-Royal London Employer`, `Employers NEST Pension`, `NI (Category A)`). */
    fun readableEmployerContribution(label: String): Boolean = readableLabel(label) && EMPLOYER_CONTRIBUTION_LABEL.matches(label)

    // The employer's National Insurance is also read under its printed name, `NI (Category A)`.
    private val EMPLOYER_CONTRIBUTION_LABEL =
        Regex("^(?:$EMPLOYER_LABEL|$BENEFIT_NAME|(?:NI|National Insurance)\\b$IN_LABEL*?)$")

    /**
     * The text lines of [payslip] laid out as this strategy's line rules read a payslip, so it is staged and imported like
     * a PDF one: it is matched to this strategy, its net pay reconciles with the bank's record and its earnings break
     * down its gross pay. Each earning shares a line with a deduction, as payslips print them; a deduction left over sits
     * after a zero amount, which no rule reads as an earning.
     */
    fun manualPayslipLines(payslip: ManualPayslip): List<String> {
        val gap = "   "
        val items =
            (0 until maxOf(payslip.earnings.size, payslip.deductions.size)).map { index ->
                val earning = payslip.earnings.getOrNull(index)?.let { "${it.label}$gap${money(it.amount)}" } ?: money(BigDecimal.ZERO)
                val deduction =
                    payslip.deductions
                        .getOrNull(index)
                        ?.let { "$gap${it.label}$gap${money(it.amount)}" }
                        .orEmpty()
                earning + deduction
            }
        val deductions = payslip.deductions.fold(BigDecimal.ZERO) { total, item -> total + item.amount }
        return listOf(
            "${payslip.employeeNumber}${gap}Filled in by hand${gap}Pay Day$gap${payDate(payslip.payDate)}",
            "${payslip.employer}${gap}Tax ${payslip.periodKind} ${payslip.periodNumber}",
            "Earnings${gap}Rate${gap}Amount${gap}Deductions${gap}Amount",
        ) + items +
            listOfNotNull(payslip.grossTaxable?.let { "Gross Taxable$gap${money(it)}" }) +
            listOf(
                "Total${gap}Earnings$gap${money(payslip.gross)}${gap}Total${gap}Deductions$gap${money(deductions)}",
                "Amount Paid$gap${money(payslip.net)}",
            ) +
            // Below the net pay, where the running totals are read from.
            accumulationLines(payslip.accumulations) +
            payslip.employerContributions.map { "${it.label}$gap${money(it.amount)}" }
    }

    // What the accumulation rules read back, labelled as the payslip labels it. The figures printed beside another one (the
    // employer's contributions, a sacrifice) are read from the middle of a line, so they follow a heading.
    private val BESIDE_ANOTHER_LABEL = Regex("^(?:$EMPLOYER_LABEL|$SACRIFICE_TO_DATE_LABEL)$")
    private val ACCUMULATION_LABEL =
        Regex(
            "^(?:$GROSS_PAY_LABEL|$TAXABLE_LABEL|$TAX_LABEL|$EMPLOYEE_NI_LABEL|$EMPLOYER_NI_TO_DATE_LABEL)$IN_LABEL*?$",
        )

    /** Whether the line rules read [label] back as a running total (`Gross Pay`, `Taxable Pay`, `Tax`, `ER-Royal London Employer`). */
    fun accumulationLabelReadable(label: String): Boolean =
        readableLabel(label) && (ACCUMULATION_LABEL.matches(label) || BESIDE_ANOTHER_LABEL.matches(label))

    private fun accumulationLines(accumulations: List<ManualItem>): List<String> {
        val gap = "   "
        return if (accumulations.isEmpty()) {
            emptyList()
        } else {
            listOf("Running Totals$gap Amount Paid") +
                accumulations.map {
                    val prefix = if (BESIDE_ANOTHER_LABEL.matches(it.label)) "Year to date$gap" else ""
                    "$prefix${it.label}$gap${money(it.amount)}"
                }
        }
    }

    private fun payDate(date: LocalDate): String =
        "${date.day.toString().padStart(2, '0')}/${date.month.number.toString().padStart(2, '0')}/${date.year}"

    /** [amount] at two decimal places, as the line rules read it (truncating any further places). */
    fun money(amount: BigDecimal): String {
        val cents = (amount * BigDecimal(CENTS_PER_UNIT.toString())).toLong()
        val units = abs(cents) / CENTS_PER_UNIT
        val fraction = (abs(cents) % CENTS_PER_UNIT).toString().padStart(2, '0')
        return "${if (cents < 0) "-" else ""}$units.$fraction"
    }

    private const val CENTS_PER_UNIT = 100L

    /**
     * Built-in PDF strategy for UK payslips (the layouts ADP's iHCM, BlueCove's and Percentile's payroll print, weekly,
     * fortnightly or monthly; Percentile's rules are in [ProcessDateLayoutRules]), and what most other payslips print
     * ([CommonPayslipRules]: a pay date in the usual formats, a labelled employee number, a `This Period` / `To Date`
     * item table, the net pay under its heading). A payslip that names its tax period but not its unit is monthly. Each
     * payslip is
     * booked through its employment's payroll account, `Payroll: <employer> #<employee number>`, which every payslip
     * leaves at zero: the gross pay arrives from the employer, every deduction leaves for whoever it's paid to (tax,
     * National Insurance and loan repayments to HMRC, a pension contribution to an account named after it), and the net
     * pay leaves for a placeholder that reconciles against the bank's own record of the salary, so that record becomes
     * `Payroll: … → bank`.
     *
     * The earnings lines (salary, bonus, a salary sacrifice's negative line) are a `breakdown` of the gross pay: booked,
     * linked to it and excluded from balances, as the gross pay already counts them. A salary sacrifice into a pension
     * (`SS-<provider>`, `Salary Exchange - <provider>`) is the exception: the employer pays it into `<provider> Pension`
     * instead of the payroll, so it is booked from the employer to that account and counted. A notional
     * item (`*Payrolled Medical`), which the gross pay leaves out, is not booked.
     *
     * One line can hold an earning and a deduction side by side, each its own row. Every row carries the `payslip`
     * attribute naming its employment (employer and employee number), its `payslip-line` and the tax period, which the
     * Payslips tab reads.
     */
    fun buildUkPayslipStrategy(
        now: Instant,
        currencyId: CurrencyId,
    ): CsvImportStrategy {
        val fieldMappings =
            mapOf(
                accountFromRules(TransferField.SOURCE_ACCOUNT),
                accountFromRules(TransferField.TARGET_ACCOUNT),
                TransferField.TIMESTAMP to
                    DateTimeParsingMapping(
                        fieldType = TransferField.TIMESTAMP,
                        dateColumnName = "payDate",
                        dateFormat = CommonPayslipRules.PAY_DATE_FORMATS,
                    ),
                TransferField.DESCRIPTION to DirectColumnMapping(fieldType = TransferField.DESCRIPTION, value = ValueExpr.of(ITEM)),
                TransferField.AMOUNT to
                    AmountParsingMapping(fieldType = TransferField.AMOUNT, mode = AmountMode.SINGLE_COLUMN, amountColumnName = AMOUNT),
                TransferField.CURRENCY to HardCodedCurrencyMapping(fieldType = TransferField.CURRENCY, currencyId = currencyId),
                TransferField.TIMEZONE to HardCodedTimezoneMapping(fieldType = TransferField.TIMEZONE, timezoneId = "Europe/London"),
            )
        val earningSide = isKind(PayslipLine.GROSS, PayslipLine.EARNING, PayslipLine.REIMBURSEMENT)
        val employerPays =
            isKind(PayslipLine.GROSS, PayslipLine.EARNING, PayslipLine.REIMBURSEMENT, PayslipLine.GROSS_TAXABLE, *ACCUMULATED_LINES)
        val completeEmployment = listOf(Condition("employer", ConditionOp.NOT_BLANK), Condition("employeeNumber", ConditionOp.NOT_BLANK))
        val rules =
            listOf(
                rule(RuleAction.Skip, conditions = listOf(Condition(LINE_KIND, ConditionOp.BLANK))),
                rule(
                    lineKind(PayslipLine.EMPLOYER_CONTRIBUTION),
                    conditions = listOf(isKind(PayslipLine.EARNING), Condition(ITEM, ConditionOp.MATCHES, BENEFIT_LABEL)),
                ),
                rule(
                    lineKind(PayslipLine.REIMBURSEMENT),
                    conditions = listOf(isKind(PayslipLine.EARNING), Condition(ITEM, ConditionOp.MATCHES, REIMBURSEMENT_LABEL)),
                ),
                rule(RuleAction.SetValue(EMPLOYMENT, RuleValue.Template("{employer} #{employeeNumber}"))),
                rule(
                    RuleAction.Attribute(
                        "payslip-line-id",
                        RuleValue.Template("{employer} #{employeeNumber} {payDate} {page}:{line} {$LINE_KIND}"),
                        uniqueIdentifier = true,
                    ),
                ),
                rule(RuleAction.Attribute(WellKnownIds.PAYSLIP_ATTR_TYPE_NAME, RuleValue.Template("{$EMPLOYMENT}"))),
                rule(RuleAction.Attribute(WellKnownIds.PAYSLIP_LINE_ATTR_TYPE_NAME, RuleValue.Template("{$LINE_KIND}"))),
                // A payslip that numbers its tax period without naming its unit is paid monthly, as most are.
                rule(
                    RuleAction.SetValue("periodKind", RuleValue.constant("Month")),
                    conditions = listOf(Condition("periodKind", ConditionOp.BLANK), Condition("periodNumber", ConditionOp.NOT_BLANK)),
                ),
                rule(
                    RuleAction.Attribute(
                        WellKnownIds.PAYSLIP_PERIOD_ATTR_TYPE_NAME,
                        RuleValue.Template("{periodKind} {periodNumber}"),
                    ),
                ),
                // A salary sacrifice the employer pays into the pension rather than the payroll: it stays a line of the gross
                // pay's breakdown, but is counted, as the money really moves from the employer to the pension.
                rule(
                    RuleAction.SetValue(SACRIFICE, RuleValue.constant("yes")),
                    conditions =
                        listOf(
                            isKind(PayslipLine.EARNING),
                            Condition(AMOUNT, ConditionOp.NEGATIVE),
                            Condition(ITEM, ConditionOp.MATCHES, "$SACRIFICE_LABEL|$SACRIFICE_PLAIN_LABEL"),
                        ),
                ),
                // Money comes into the payroll when it is earned, and goes back when an earning or a deduction is negative.
                incomingWhen(Condition(SACRIFICE, ConditionOp.NOT_BLANK)),
                incomingWhen(employerPays, Condition(AMOUNT, ConditionOp.POSITIVE)),
                rule(
                    RuleAction.Exclude(RuleValue.constant(GROSS_TAXABLE_EXCLUSION_REASON)),
                    conditions = listOf(isKind(PayslipLine.GROSS_TAXABLE)),
                ),
                rule(
                    RuleAction.Exclude(RuleValue.constant(ACCUMULATED_EXCLUSION_REASON)),
                    conditions = listOf(isKind(*ACCUMULATED_LINES)),
                ),
                incomingWhen(isKind(PayslipLine.DEDUCTION), Condition(AMOUNT, ConditionOp.NEGATIVE)),
                rule(
                    RuleAction.Exclude(RuleValue.constant(WellKnownIds.BREAKDOWN_EXCLUSION_REASON)),
                    conditions =
                        listOf(
                            isKind(PayslipLine.EARNING, PayslipLine.REIMBURSEMENT),
                            Condition(SACRIFICE, ConditionOp.BLANK),
                            Condition(GROSS_TOTAL_SEEN, ConditionOp.NOT_BLANK),
                        ),
                ),
                rule(RuleAction.Leg(GROUP, LegRole.Member), conditions = listOf(earningSide)),
                // The employer pays its own contribution straight into the pension: it never passes through the payroll, and
                // adds to the pay rather than coming out of it, so the payslip still adds up without it.
                // The pension is the row's own account, as with a salary sacrifice: money comes into it from the employer. The
                // employer is then not an account the payslip books as its own, which the bank's record of the salary needs.
                // A negative one (a benefit reversed) goes the other way.
                incomingWhen(isKind(PayslipLine.EMPLOYER_CONTRIBUTION), Condition(AMOUNT, ConditionOp.POSITIVE)),
                rule(
                    RuleAction.SetDirection(incoming = false),
                    conditions = listOf(isKind(PayslipLine.EMPLOYER_CONTRIBUTION), Condition(AMOUNT, ConditionOp.NEGATIVE)),
                ),
                accounts(
                    AccountSide.TARGET,
                    naming("employer"),
                    conditions = completeEmployment + isKind(PayslipLine.EMPLOYER_CONTRIBUTION),
                ),
                accounts(
                    AccountSide.SOURCE,
                    naming(ITEM, pattern = EMPLOYER_NI_LABEL, name = "HMRC"),
                    naming(ITEM, pattern = EMPLOYER_NEST_LABEL, name = "Employees Nest Pension"),
                    naming(ITEM, pattern = EMPLOYER_PROVIDER_LABEL, name = $$"${provider} Pension"),
                    naming(ITEM, pattern = EMPLOYER_PENSION_LABEL, name = $$"${provider} Pension"),
                    naming(ITEM, pattern = EMPLOYER_PLAIN_PENSION_LABEL, name = PLAIN_PENSION),
                    naming(ITEM),
                    conditions = listOf(isKind(PayslipLine.EMPLOYER_CONTRIBUTION)),
                ),
                // The pension is the sacrifice's own account, not the employer: the employer is the other side of the bank's
                // record of the net pay, which the payslip's own accounts never touch.
                accounts(
                    AccountSide.SOURCE,
                    naming(ITEM, pattern = SACRIFICE_LABEL, name = $$"${provider} Pension"),
                    naming(ITEM, pattern = SACRIFICE_PLAIN_LABEL, name = PLAIN_PENSION),
                    conditions = completeEmployment + Condition(SACRIFICE, ConditionOp.NOT_BLANK),
                ),
                accounts(AccountSide.SOURCE, naming(EMPLOYMENT, pattern = """^\S.* #\d+$""", name = "Payroll: {value}")),
                accounts(AccountSide.TARGET, naming("employer"), conditions = listOf(employerPays)),
                accounts(
                    AccountSide.TARGET,
                    naming(ITEM, pattern = HMRC_LABEL, name = "HMRC"),
                    naming(ITEM),
                    conditions = listOf(isKind(PayslipLine.DEDUCTION)),
                ),
                accounts(
                    AccountSide.TARGET,
                    // The payslip names no bank: the bank's own record of the salary says which.
                    fixedNaming(ITEM, "Salary paid", unidentified = true),
                    conditions = listOf(isKind(PayslipLine.NET)),
                ),
            )
        return CsvImportStrategy(
            id = CsvImportStrategyId(ukPayslipStrategyId),
            name = "UK Payslips",
            config =
                CsvStrategyConfig(
                    identificationColumns = PdfLineConfig.BASE_COLUMNS.toSet(),
                    fieldMappings = fieldMappings,
                    rules = rules,
                    legGroups =
                        listOf(
                            LegGroupRule(
                                name = GROUP,
                                key = listOf(ValueExpr.of("employer"), ValueExpr.of("employeeNumber"), ValueExpr.of("payDate")),
                                assembly =
                                    LegAssembly.Linked(
                                        relationshipTypeName = WellKnownIds.BREAKDOWN_RELATIONSHIP_TYPE_NAME,
                                        anchorWhen = listOf(isKind(PayslipLine.GROSS)),
                                    ),
                            ),
                        ),
                    contentMatchRules =
                        listOf(
                            Condition(PdfLineConfig.TEXT, ConditionOp.MATCHES, CommonPayslipRules.RECOGNISED),
                            Condition(PdfLineConfig.TEXT, ConditionOp.MATCHES, ProcessDateLayoutRules.HEADER),
                        ),
                    crossSourceReconcileWindow = SettlementWindow.Elapsed(QIF_STATEMENT_RECONCILE_WINDOW_SECONDS),
                    placeholderReconcileWindow = STATEMENT_PLACEHOLDER_WINDOW,
                    pdfLines = PdfLineConfig(lineRules),
                ),
            createdAt = now,
            updatedAt = now,
        )
    }
}
