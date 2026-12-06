package com.moneymanager.builtin

import com.moneymanager.builtin.UkPayslipStrategies.EMPLOYEE_NI_LABEL
import com.moneymanager.builtin.UkPayslipStrategies.EMPLOYEE_NUMBER
import com.moneymanager.builtin.UkPayslipStrategies.EMPLOYER_NI_TO_DATE_LABEL
import com.moneymanager.builtin.UkPayslipStrategies.GROSS_PAY_LABEL
import com.moneymanager.builtin.UkPayslipStrategies.ITEM
import com.moneymanager.builtin.UkPayslipStrategies.MONEY
import com.moneymanager.builtin.UkPayslipStrategies.PAY_DATE
import com.moneymanager.builtin.UkPayslipStrategies.POSITIVE_MONEY
import com.moneymanager.builtin.UkPayslipStrategies.YEAR_TO_DATE
import com.moneymanager.builtin.UkPayslipStrategies.grossTotalSeen
import com.moneymanager.builtin.UkPayslipStrategies.lineKind
import com.moneymanager.domain.model.PayslipLine
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.rules.CaptureTarget
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.StrategyRule

/**
 * The line rules for payslips whose header reads `Ref.  Employee Name  Process Date  N.I. Number` (Percentile's payroll).
 * They add to [UkPayslipStrategies]'s own rules and only ever fire on such a payslip, so ADP's and BlueCove's rows are
 * unchanged.
 */
internal object ProcessDateLayoutRules {
    /** What selects this layout: its header, which names the National Insurance number beside the process date. */
    const val HEADER = """\bProcess +Date\b.*\bN\.?I\.? +Number\b"""

    // Below the header the layout has no totals row: the page is split at `This Period   Year To date`, and the net pay is a
    // bare amount on the line above a bare `Net Pay`, so every amount alone on a line is staged for that label to name.
    private val processHeaderSeen = Condition("processHeader", ConditionOp.EXISTS)
    private val afterThisPeriod = listOf(Condition("totalsSeen", ConditionOp.EXISTS), processHeaderSeen)

    // A year-to-date figure of that layout, printed alone or beside the period's own (`Total Gross Pay  3000.00  Total Gross
    // Pay TD  9000.00`). Its item is named as ADP's payslips name the same total, so editing the payslip reads it back.
    private fun toDate(
        label: String,
        item: String,
        kind: PayslipLine,
    ) = rule(
        RuleAction.Capture(
            PdfLineConfig.TEXT,
            "^(?:.*? {2,})?$label {2,}(?<amount>$MONEY)(?: {2,}.*)?$",
            CaptureTarget.NEW_ROW,
        ),
        RuleAction.SetValue(ITEM, RuleValue.constant("$YEAR_TO_DATE $item")),
        lineKind(kind),
        conditions = afterThisPeriod,
        name = "Year to date $item",
    )

    val rules: List<StrategyRule> =
        listOf(
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^.*(?<processHeader>$HEADER)", CaptureTarget.DOCUMENT),
                name = "Process date header",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^$EMPLOYEE_NUMBER {2,}\S.*? {2,}(?<payDate>$PAY_DATE)\b""",
                    CaptureTarget.DOCUMENT,
                ),
                conditions = listOf(processHeaderSeen),
                name = "Employee number and process date",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    """^Payment Period *:? *(?<periodKind>Month|Week)(?:ly)?\b""",
                    CaptureTarget.DOCUMENT,
                ),
                name = "Payment period",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<totalsSeen>This Period)\\b",
                    CaptureTarget.DOCUMENT,
                ),
                conditions = listOf(Condition("itemsStarted", ConditionOp.EXISTS), processHeaderSeen),
                name = "Period totals start",
            ),
            grossTotalSeen("^Total Gross Pay", conditions = afterThisPeriod),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^Total Gross Pay {2,}(?<amount>$MONEY)(?: {2,}Total Gross Pay TD {2,}$MONEY)?$",
                    CaptureTarget.NEW_ROW,
                ),
                RuleAction.SetValue(ITEM, RuleValue.constant("Gross pay")),
                lineKind(PayslipLine.GROSS),
                conditions = afterThisPeriod,
                name = "Total gross pay",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^Gross for Tax {2,}(?<amount>$MONEY)(?: {2,}Gross for Tax TD {2,}$MONEY)?$",
                    CaptureTarget.NEW_ROW,
                ),
                RuleAction.SetValue(ITEM, RuleValue.constant("Gross taxable")),
                lineKind(PayslipLine.GROSS_TAXABLE),
                conditions = afterThisPeriod,
                name = "Gross for tax",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^(?<item>Employer NI) {2,}(?<amount>$POSITIVE_MONEY)(?: {2,}.*)?$",
                    CaptureTarget.NEW_ROW,
                ),
                lineKind(PayslipLine.EMPLOYER_CONTRIBUTION),
                conditions = afterThisPeriod,
                name = "Employer NI",
            ),
            rule(
                RuleAction.Capture(
                    PdfLineConfig.TEXT,
                    "^Er Pension {2,}(?<amount>$POSITIVE_MONEY)(?: {2,}.*)?$",
                    CaptureTarget.NEW_ROW,
                ),
                RuleAction.SetValue(ITEM, RuleValue.constant("Employer Pension")),
                lineKind(PayslipLine.EMPLOYER_CONTRIBUTION),
                conditions = afterThisPeriod,
                name = "Employer pension",
            ),
            toDate("Total Gross Pay TD", GROSS_PAY_LABEL, PayslipLine.ACCUMULATED_GROSS),
            toDate("Gross for Tax TD", "Taxable Pay", PayslipLine.ACCUMULATED_GROSS_TAXABLE),
            toDate("(?i:Tax paid) TD", "Tax", PayslipLine.ACCUMULATED_DEDUCTION),
            toDate("National Insurance TD", EMPLOYEE_NI_LABEL, PayslipLine.ACCUMULATED_DEDUCTION),
            // An older print splits the label, so the year to date figure comes first and its `TD` on the line below.
            toDate("National Insurance", EMPLOYEE_NI_LABEL, PayslipLine.ACCUMULATED_DEDUCTION),
            toDate("Employer NI TD", EMPLOYER_NI_TO_DATE_LABEL, PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION),
            toDate("Er Pension TD", "Employer Pension", PayslipLine.ACCUMULATED_EMPLOYER_CONTRIBUTION),
            // Every amount alone on a line is a row of its own, so the `Net Pay` label printed under one can name it.
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^(?<amount>$MONEY)$", CaptureTarget.NEW_ROW),
                conditions = afterThisPeriod,
                name = "Amount alone below the totals",
            ),
            rule(
                RuleAction.Capture(PdfLineConfig.TEXT, "^Net Pay$", CaptureTarget.ROW),
                RuleAction.SetValue(ITEM, RuleValue.constant("Net pay")),
                lineKind(PayslipLine.NET),
                conditions = afterThisPeriod,
                name = "Net pay above its label",
            ),
        )
}
