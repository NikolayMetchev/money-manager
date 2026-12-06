package com.moneymanager.builtin

import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.builtin.StatementDefaults.QIF_STATEMENT_RECONCILE_WINDOW_SECONDS
import com.moneymanager.builtin.StatementDefaults.STATEMENT_PLACEHOLDER_WINDOW
import com.moneymanager.builtin.UkPayslipStrategies.EMPLOYEE_NUMBER
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.P60Line
import com.moneymanager.domain.model.WellKnownIds
import com.moneymanager.domain.model.csvstrategy.AmountMode
import com.moneymanager.domain.model.csvstrategy.AmountParsingMapping
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvStrategyConfig
import com.moneymanager.domain.model.csvstrategy.DateTimeParsingMapping
import com.moneymanager.domain.model.csvstrategy.DirectColumnMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedCurrencyMapping
import com.moneymanager.domain.model.csvstrategy.HardCodedTimezoneMapping
import com.moneymanager.domain.model.csvstrategy.PdfLineConfig
import com.moneymanager.domain.model.csvstrategy.TransferField
import com.moneymanager.domain.model.rules.AccountSide
import com.moneymanager.domain.model.rules.CaptureTarget
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.ConditionOp
import com.moneymanager.domain.model.rules.RuleAction
import com.moneymanager.domain.model.rules.RuleValue
import com.moneymanager.domain.model.rules.SettlementWindow
import com.moneymanager.domain.model.rules.StrategyRule
import com.moneymanager.domain.model.rules.ValueExpr
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** The built-in UK P60 strategy: HMRC's end-of-year certificate (the eP60 an employer's payroll prints). */
object UkP60Strategies {
    private val ukP60StrategyId: Uuid = Uuid.parse("00000000-0000-0000-0000-00000000001e")

    /** The column the line rules put each row's [P60Line] in. */
    const val LINE_KIND: String = "lineKind"

    /** The column holding each row's item: the figure's name (`Pay`, `Income tax`). */
    const val ITEM: String = "item"

    /** The column holding each row's amount. */
    const val AMOUNT: String = "amount"

    private const val EMPLOYMENT = "employment"
    private const val STAMP = "p60Date"
    private const val MONEY = """-?[\d,]+\.\d\d"""

    private fun lineKind(kind: P60Line) = RuleAction.SetValue(LINE_KIND, RuleValue.constant(kind.value))

    private fun isKind(vararg kinds: P60Line) = Condition(LINE_KIND, ConditionOp.IN, kinds.joinToString(",") { it.value })

    private fun row(
        pattern: String,
        kind: P60Line,
        item: String,
        name: String,
    ) = rule(
        RuleAction.Capture(PdfLineConfig.TEXT, pattern, CaptureTarget.NEW_ROW),
        RuleAction.SetValue(ITEM, RuleValue.constant(item)),
        lineKind(kind),
        name = name,
    )

    private fun document(
        pattern: String,
        name: String,
        conditions: List<Condition> = emptyList(),
    ) = rule(RuleAction.Capture(PdfLineConfig.TEXT, pattern, CaptureTarget.DOCUMENT), conditions = conditions, name = name)

    // The employee number is the part of the works/payroll number before the slash (`1258/A0K1`), which is what a
    // payslip prints, so a P60 and its payslips name one employment. A filled-in P60 labels it instead.
    private const val EMPLOYEE_NUMBER_LINE =
        """^(?:[A-Z]{2}(?: ?\d\d){3} ?[A-Z] {2,}|Employee Works/Payroll Number {2,})$EMPLOYEE_NUMBER(?:/\S+)?$"""

    private val lineRules: List<StrategyRule> =
        listOf(
            document("""^P60 End of Year Certificate +(?<taxYear>\d{4})-\d\d\b""", "Tax year"),
            document("^Tax Year to \\d+ April (?<endYear>\\d{4})$", "Tax year end"),
            // The line after the "Pay As You Earn" heading is the employer's name. This rule comes first, as a line's rules
            // see what the ones before them captured: the heading's own line must not read as the name.
            document(
                "^(?<employer>\\S.*?)\\s*$",
                "Employer",
                conditions = listOf(Condition("payeSeen", ConditionOp.EXISTS), Condition("employer", ConditionOp.MISSING)),
            ),
            document("^(?<payeSeen>Pay ?As ?You ?Earn)$", "Employer follows"),
            document(EMPLOYEE_NUMBER_LINE, "Employee number"),
            document("^Final Tax Code {2,}(?<taxCode>\\S+(?: \\S+)*)$", "Tax code"),
            document(
                """^(?<niLetter>[A-Z]) {2,}(?<niLel>\d+) {2,}(?<niPt>\d+) {2,}(?<niUel>\d+) {2,}$MONEY\b""",
                "National Insurance bands",
            ),
            row("^Total for year +(?<amount>$MONEY) +$MONEY\\b", P60Line.PAY, "Pay", "Pay"),
            row("^Total for year +$MONEY +(?<amount>$MONEY)\\b", P60Line.TAX, "Income tax", "Tax"),
            row(
                """^(?<niRow>[A-Z]) {2,}\d+ {2,}\d+ {2,}\d+ {2,}(?<amount>$MONEY)\b""",
                P60Line.NATIONAL_INSURANCE,
                "National Insurance",
                "National Insurance",
            ),
            // A printed P60's loan figures sit in a box whose label and amount are on different lines, so they are only
            // read from a filled-in P60, which prints them beside their label.
            row("^Student Loan deductions {2,}(?<amount>$MONEY)$", P60Line.STUDENT_LOAN, "Student loan", "Student loan"),
            row(
                "^Postgraduate Loan deductions {2,}(?<amount>$MONEY)$",
                P60Line.POSTGRADUATE_LOAN,
                "Postgraduate loan",
                "Postgraduate loan",
            ),
        )

    /** A P60 a person fills in, in the terms its rows are booked from. */
    data class ManualP60(
        val employer: String,
        val employeeNumber: String,
        /** The year the tax year starts in (`2024` for 2024-25). */
        val taxYear: Int,
        val taxCode: String,
        val niLetter: String,
        val niBands: Triple<Long, Long, Long>,
        val pay: BigDecimal,
        val tax: BigDecimal,
        val employeeNi: BigDecimal,
        val studentLoan: BigDecimal,
        val postgraduateLoan: BigDecimal,
    )

    /** Whether the line rules read [employer] back as the employer: a line starting with a visible character. */
    fun readableEmployer(employer: String): Boolean = employer.isNotBlank() && employer == employer.trim()

    /**
     * The text lines of [p60] laid out as this strategy's line rules read a P60, so it is staged and imported like a
     * PDF one. A loan that is zero prints no line, as the rules read none from a printed P60.
     */
    fun manualP60Lines(p60: ManualP60): List<String> {
        val gap = "   "
        val short = (p60.taxYear + 1).toString().takeLast(2)
        val [lel, pt, uel] = p60.niBands
        return listOfNotNull(
            "P60 End of Year Certificate$gap${p60.taxYear}-$short",
            "Tax Year to 5 April ${p60.taxYear + 1}",
            "PayAsYouEarn",
            p60.employer,
            "Employee Works/Payroll Number$gap${p60.employeeNumber}",
            "${p60.niLetter}$gap$lel$gap$pt$gap$uel$gap${UkPayslipStrategies.money(p60.employeeNi)}",
            "Total for year$gap${UkPayslipStrategies.money(p60.pay)}$gap${UkPayslipStrategies.money(p60.tax)}",
            "Final Tax Code$gap${p60.taxCode}",
            "Student Loan deductions$gap${UkPayslipStrategies.money(p60.studentLoan)}".takeIf {
                p60.studentLoan.compareTo(BigDecimal.ZERO) != 0
            },
            "Postgraduate Loan deductions$gap${UkPayslipStrategies.money(p60.postgraduateLoan)}"
                .takeIf { p60.postgraduateLoan.compareTo(BigDecimal.ZERO) != 0 },
        )
    }

    /**
     * Built-in PDF strategy for the UK P60 (the layout HMRC's eP60 prints). Each figure of the year (the pay, the tax, the
     * employee's National Insurance, a loan) is booked through the same `Payroll: <employer> #<employee number>` account
     * the payslips use, dated 5 April: the pay arrives from the employer and the rest leaves for HMRC. The payslips
     * already book all of that, so every figure is excluded from balances: it is there to be checked against the
     * payslips, never counted.
     *
     * Every row carries the `p60` attribute naming its employment, its `p60-line` and `p60-tax-year`, and the tax code and
     * National Insurance details the certificate carries, which the P60 tab reads.
     */
    fun buildUkP60Strategy(
        now: Instant,
        currencyId: CurrencyId,
    ): CsvImportStrategy {
        val fieldMappings =
            mapOf(
                accountFromRules(TransferField.SOURCE_ACCOUNT),
                accountFromRules(TransferField.TARGET_ACCOUNT),
                TransferField.TIMESTAMP to
                    DateTimeParsingMapping(fieldType = TransferField.TIMESTAMP, dateColumnName = STAMP, dateFormat = "dd/MM/yyyy"),
                TransferField.DESCRIPTION to DirectColumnMapping(fieldType = TransferField.DESCRIPTION, value = ValueExpr.of(ITEM)),
                TransferField.AMOUNT to
                    AmountParsingMapping(fieldType = TransferField.AMOUNT, mode = AmountMode.SINGLE_COLUMN, amountColumnName = AMOUNT),
                TransferField.CURRENCY to HardCodedCurrencyMapping(fieldType = TransferField.CURRENCY, currencyId = currencyId),
                TransferField.TIMEZONE to HardCodedTimezoneMapping(fieldType = TransferField.TIMEZONE, timezoneId = "Europe/London"),
            )
        val rules =
            listOf(
                rule(RuleAction.Skip, conditions = listOf(Condition(LINE_KIND, ConditionOp.BLANK))),
                rule(RuleAction.SetValue(EMPLOYMENT, RuleValue.Template("{employer} #{employeeNumber}"))),
                // A tax year ends on 5 April.
                rule(RuleAction.SetValue(STAMP, RuleValue.Template("05/04/{endYear}"))),
                rule(
                    RuleAction.Attribute(
                        "p60-line-id",
                        RuleValue.Template("{employer} #{employeeNumber} {taxYear} {$LINE_KIND} {niRow}"),
                        uniqueIdentifier = true,
                    ),
                ),
                rule(RuleAction.Attribute(WellKnownIds.P60_ATTR_TYPE_NAME, RuleValue.Template("{$EMPLOYMENT}"))),
                rule(RuleAction.Attribute(WellKnownIds.P60_LINE_ATTR_TYPE_NAME, RuleValue.Template("{$LINE_KIND}"))),
                rule(RuleAction.Attribute(WellKnownIds.P60_TAX_YEAR_ATTR_TYPE_NAME, RuleValue.Template("{taxYear}"))),
                rule(
                    RuleAction.Attribute(WellKnownIds.P60_TAX_CODE_ATTR_TYPE_NAME, RuleValue.Template("{taxCode}")),
                    conditions = listOf(Condition("taxCode", ConditionOp.NOT_BLANK)),
                ),
                rule(
                    RuleAction.Attribute(WellKnownIds.P60_NI_LETTER_ATTR_TYPE_NAME, RuleValue.Template("{niLetter}")),
                    conditions = listOf(Condition("niLetter", ConditionOp.NOT_BLANK)),
                ),
                rule(
                    RuleAction.Attribute(WellKnownIds.P60_NI_BANDS_ATTR_TYPE_NAME, RuleValue.Template("{niLel}/{niPt}/{niUel}")),
                    conditions = listOf(Condition("niLel", ConditionOp.NOT_BLANK)),
                ),
                rule(RuleAction.Exclude(RuleValue.constant(WellKnownIds.P60_EXCLUSION_REASON))),
                // The pay arrives in the payroll account from the employer; the rest leaves it for HMRC.
                incomingWhen(isKind(P60Line.PAY)),
                accounts(AccountSide.SOURCE, naming(EMPLOYMENT, name = "Payroll: {value}")),
                accounts(AccountSide.TARGET, naming("employer"), conditions = listOf(isKind(P60Line.PAY))),
                accounts(
                    AccountSide.TARGET,
                    fixedNaming(ITEM, "HMRC"),
                    conditions = listOf(isKind(P60Line.TAX, P60Line.NATIONAL_INSURANCE, P60Line.STUDENT_LOAN, P60Line.POSTGRADUATE_LOAN)),
                ),
            )
        return CsvImportStrategy(
            id = CsvImportStrategyId(ukP60StrategyId),
            name = "UK P60",
            config =
                CsvStrategyConfig(
                    identificationColumns = PdfLineConfig.BASE_COLUMNS.toSet(),
                    fieldMappings = fieldMappings,
                    rules = rules,
                    contentMatchRules =
                        listOf(Condition(PdfLineConfig.TEXT, ConditionOp.MATCHES, "^P60 End of Year Certificate\\b")),
                    crossSourceReconcileWindow = SettlementWindow.Elapsed(QIF_STATEMENT_RECONCILE_WINDOW_SECONDS),
                    placeholderReconcileWindow = STATEMENT_PLACEHOLDER_WINDOW,
                    pdfLines = PdfLineConfig(lineRules),
                ),
            createdAt = now,
            updatedAt = now,
        )
    }
}
