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
import com.moneymanager.domain.model.rules.Extraction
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
    private const val MAX_NAME_WORDS = 8
    private const val STAMP = "p60Date"

    // An OCR may read a space before the decimal point (`44644 .28`); the strategy rules take it out.
    private const val MONEY = """-?[\d,]+ ?\.\d\d"""

    private fun lineKind(kind: P60Line) = RuleAction.SetValue(LINE_KIND, RuleValue.constant(kind.value))

    private fun isKind(vararg kinds: P60Line) = Condition(LINE_KIND, ConditionOp.IN, kinds.joinToString(",") { it.value })

    private fun row(
        pattern: String,
        kind: P60Line,
        item: String,
        name: String,
        conditions: List<Condition> = emptyList(),
    ) = rule(
        RuleAction.Capture(PdfLineConfig.TEXT, pattern, CaptureTarget.NEW_ROW),
        RuleAction.SetValue(ITEM, RuleValue.constant(item)),
        lineKind(kind),
        conditions = conditions,
        name = name,
    )

    private fun document(
        pattern: String,
        name: String,
        conditions: List<Condition> = emptyList(),
        vararg then: RuleAction,
    ) = rule(
        RuleAction.Capture(PdfLineConfig.TEXT, pattern, CaptureTarget.DOCUMENT),
        *then,
        conditions = conditions,
        name = name,
    )

    // A label some layouts print alone, with its value on the line after: the marker is set on the label's line, and the
    // value rule (listed before the marker, so the label's own line never reads as its value) reads the next line once.
    private fun follows(
        marker: String,
        value: String,
    ) = listOf(Condition(marker, ConditionOp.EXISTS), Condition(value, ConditionOp.MISSING))

    // The employee number is the part of the works/payroll number before the slash (`1258/A0K1`), which is what a
    // payslip prints, so a P60 and its payslips name one employment. Printed P60s put it after the National Insurance
    // number (some with text from another box before it); a filled-in P60 labels it instead.
    private const val EMPLOYEE_NUMBER_LINE =
        """(?:\b[A-Z]{2}(?: *\d\d){3} *[A-Z] {2,}|^Employee Works/Payroll Number {2,})$EMPLOYEE_NUMBER(?:/\S+)?$"""

    // A tax code's shape (`1257L`, `K485`, `0T`, `BR`), with its week 1/month 1 basis when it has one. A scan's codes are
    // read only where a line holds one, so the shape keeps a stray word from reading as a code.
    private const val TAX_CODE = """(?<taxCode>[SC]?(?:K\d{1,4}|\d{1,4}[A-Z]|BR|D[0-2]|NT|0T))(?: ?(?<taxBasis>[WM]1|X))?"""

    // A code on a week 1/month 1 basis may print its basis apart (`0T  M1`); it is kept as HMRC writes it, `0TM1`.
    private val joinTaxBasis = RuleAction.SetValue("taxCode", RuleValue.Template("{taxCode}{taxBasis}"))

    // A company's name as a scanned form's column holds it: words at most a few spaces apart (an OCR leaves wide gaps
    // inside a name too), ending in the company's suffix, with a wide gap or the line's end after it.
    private const val COMPANY =
        """(?i)(?:^|(?<= {5}))(?<employer>[A-Z0-9][^ |\[\]]*(?: {1,4}[^ |\[\]]+)*? {1,4}(?:LTD|LIMITED|PLC|LLP)\.?)(?= {5,}|\s*$)"""

    /**
     * The year's pay and tax read from a line [pattern] holds both of, where `{pay}` and `{tax}` stand for the two
     * amounts: a row for each, and the `totalRead` mark that keeps every other way of reading them from reading again.
     */
    private fun totals(
        pattern: String,
        name: String,
        conditions: List<Condition> = emptyList(),
    ): List<StrategyRule> {
        val unread = conditions + Condition("totalRead", ConditionOp.MISSING)

        fun with(
            pay: String,
            tax: String,
        ) = pattern.replace("{pay}", pay).replace("{tax}", tax)
        return listOf(
            row(with("(?<amount>$MONEY)", MONEY), P60Line.PAY, "Pay", "Pay ($name)", unread),
            row(with(MONEY, "(?<amount>$MONEY)"), P60Line.TAX, "Income tax", "Tax ($name)", unread),
            document("(?<totalRead>${with(MONEY, MONEY)})", "Totals read ($name)", unread),
        )
    }

    // The earnings bands before the employee's contributions: three (a fourth on later forms), then, on a 2002 form, the
    // employee's and employer's total.
    private const val NI_BANDS = """\d+ {2,}\d+ {2,}\d+(?: {2,}\d+)? {2,}(?:$MONEY {2,})?"""

    // The form's title, however a scan reads it: words dropped (`P60  of  Certificate`, `End     Year Certificate`) or
    // split over two lines (`P60 End of Year`).
    private const val P60_TITLE =
        """(?i)^\W*P60\b.{0,60}\b(?:End|Certificate)\b|\bEnd\b.{0,12}\bYear\b.{0,4}\bCertificate\b"""

    // The employer's name with its words one space apart: one rewrite per word count, each leaving any other count as it is.
    private val singleSpaced: List<RuleAction> =
        (2..MAX_NAME_WORDS).map { words ->
            val pattern = (1..words).joinToString("""\s+""", "^", "$") { """(\S+)""" }
            val output = (1..words).joinToString(" ") { $$"$$$it" }
            RuleAction.SetValue("employer", RuleValue.read("employer", extraction = Extraction(pattern, output)))
        }

    // A pair of amounts alone on a line, as the older ADP layout prints each of its pay and tax rows (a student loan's
    // whole pounds may follow).
    private const val PAIR = """^{pay} {3,}{tax}(?: {3,}\d+)?\s*$"""

    private val lineRules: List<StrategyRule> =
        listOf(
            // The year a P60 certifies ends on the 5 April it names; older forms print the year alone, at the end of a
            // line after their "Tax year to 5 April" label.
            document("""(?i)\bTax Year to 5 April +(?<endYear>\d{4})\b""", "Tax year end"),
            document(""" {4,}(?<endYear>(?:19|20)\d\d)\s*$""", "Tax year end on a later line", follows("yearSeen", "endYear")),
            document("""(?i)(?<yearSeen>\bTax +Year|\byear +to\b|\bto +5 +April\b)""", "Tax year end follows"),
            // The line after the "Pay As You Earn" heading (an eP60) or the employer's address label (a substitute P60) is
            // the employer's name, except the "Other details" heading a substitute's columns put between them. This rule
            // comes first, as a line's rules see what the ones before them captured: the heading's own line must not
            // read as the name.
            document(
                """^(?!Other details\b)(?<employer>\S.*?)\s*$""",
                "Employer",
                conditions = follows("payeSeen", "employer"),
            ),
            document("""(?<payeSeen>^Pay ?As ?You ?Earn$|\bemployer.s full name and address\b)""", "Employer follows"),
            // A scan's employer is the first company name after its "name and address" label, in whichever column.
            document(COMPANY, "Employer on a scan", conditions = follows("addressSeen", "employer")),
            document("""(?i)(?<addressSeen>\bname +and +add)""", "Employer on a scan follows"),
            document(EMPLOYEE_NUMBER_LINE, "Employee number"),
            document("""(?i)^Payroll no\.? +\d+ +/ +[0oO]*(?<employeeNumber>\d+)\b""", "Employee number after a department"),
            // In a scan's boxes the number follows its label: alone in a box, or after the employee's names (and before
            // a payroll office's number).
            document(
                """[|\[_] *[0oO]*(?<employeeNumber>[1-9]\d*)(?:/[A-Z0-9]+)? *[|\]]?\s*$""",
                "Employee number in a box",
                conditions = follows("worksSeen", "employeeNumber"),
            ),
            document(
                """ {3,}[0oO]*(?<employeeNumber>[1-9]\d*) {3,}\(\d+\)\s*$""",
                "Employee number after the names",
                conditions = follows("worksSeen", "employeeNumber"),
            ),
            document("""(?i)(?<worksSeen>works ?/ ?payroll number)""", "Employee number follows"),
            document("""(?i)^Final Tax Code {2,}(?<taxCode>\S+)(?: +(?<taxBasis>[WM]1|X))?$""", "Tax code", then = arrayOf(joinTaxBasis)),
            document(
                """(?:^|.* {2,})$TAX_CODE\s*$""",
                "Tax code on a later line",
                conditions = follows("taxCodeFollows", "taxCode"),
                then = arrayOf(joinTaxBasis),
            ),
            document("""(?i)(?<taxCodeFollows>\bFinal Tax Code\b)""", "Tax code follows"),
            // Some forms print the code beside the year's totals, below their label.
            document(
                """^$MONEY +$MONEY {2,}$TAX_CODE\s*$""",
                "Tax code beside the totals",
                conditions = follows("totalFollows", "taxCode"),
                then = arrayOf(joinTaxBasis),
            ),
            document(
                """^(?<niLetter>[A-Z]) {2,}(?<niLel>\d+) {2,}(?<niPt>\d+) {2,}(?<niUel>\d+) {2,}$MONEY\b""",
                "National Insurance bands",
            ),
            // The employee's contributions are the last amount after the earnings bands (a 2002 form puts the employee's
            // and employer's total before it). A scan may lose the table letter, and later forms add a fourth band.
            row(
                "^(?:(?<niRow>[A-Z]) {2,})?$NI_BANDS(?<amount>$MONEY)\\b",
                P60Line.NATIONAL_INSURANCE,
                "National Insurance",
                "National Insurance",
                listOf(Condition("niRead", ConditionOp.MISSING)),
            ),
            document(
                "^(?<niRead>(?:[A-Z] {2,})?$NI_BANDS$MONEY)\\b",
                "National Insurance read",
                listOf(Condition("niRead", ConditionOp.MISSING)),
            ),
        ) +
            totals("""\bTotal for year +{pay} +{tax}\b""", "beside the label") +
            // The pay beside the label and the tax on the line below it.
            listOf(
                row(
                    """\bTotal for year +(?<amount>$MONEY)\s*$""",
                    P60Line.PAY,
                    "Pay",
                    "Pay beside the label, tax below",
                    listOf(Condition("totalRead", ConditionOp.MISSING)),
                ),
                document(
                    """(?<taxFollows>\bTotal for year +$MONEY)\s*$""",
                    "Tax follows",
                    listOf(Condition("totalRead", ConditionOp.MISSING)),
                ),
                row("""^(?<amount>$MONEY)\s*$""", P60Line.TAX, "Income tax", "Tax below the pay", follows("taxFollows", "totalRead")),
                document("""^(?<totalRead>$MONEY)\s*$""", "Totals read (tax below the pay)", follows("taxFollows", "totalRead")),
            ) +
            // The label alone, with both amounts on a later line (a tax code may follow them).
            totals("""^{pay} +{tax}(?: {2,}\S.*)?$""", "below the label", follows("totalFollows", "totalRead")) +
            listOf(document("""^\W*(?<totalFollows>Total for year)\W*$""", "Totals follow")) +
            // Previous employments, this employment and the total on one line: the total is the last pair. With no
            // previous employment this employment's pair is the total, which a scan reads more reliably.
            totals("""^$MONEY +$MONEY +$MONEY +$MONEY +{pay} +{tax}\s*$""", "previous, this and total") +
            totals("""^0\.00 +0\.00 +{pay} +{tax}\b""", "this employment, none before") +
            // The older ADP layout prints three pairs after the National Insurance table, each above its label: previous
            // employments, this employment, and the total for the year.
            totals(PAIR, "third pair", listOf(Condition("pair2", ConditionOp.EXISTS))) +
            listOf(
                document("(?<pair2>${PAIR.replace("{pay}", MONEY).replace("{tax}", MONEY)})", "Second pair", follows("pair1", "pair2")),
                document("(?<pair1>${PAIR.replace("{pay}", MONEY).replace("{tax}", MONEY)})", "First pair", follows("niRead", "pair1")),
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
     * Every row carries the `p60` attribute naming its employment, its `p60-line` (its date, 5 April, says the tax year), and the tax code and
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
                // A scan may leave wide gaps between a name's words (`KBC  INVESTMENTS  LTD`) and a space before an amount's
                // decimal point; one space apart, the name is the one its payslips print.
                rule(*singleSpaced.toTypedArray()),
                rule(RuleAction.SetValue(AMOUNT, RuleValue.read(AMOUNT, extraction = Extraction("""^(-?[\d,]+) \.(\d\d)$""", "$1.$2")))),
                rule(RuleAction.SetValue(EMPLOYMENT, RuleValue.Template("{employer} #{employeeNumber}"))),
                // A tax year ends on 5 April.
                rule(RuleAction.SetValue(STAMP, RuleValue.Template("05/04/{endYear}"))),
                rule(
                    RuleAction.Attribute(
                        "p60-line-id",
                        RuleValue.Template("{employer} #{employeeNumber} {endYear} {$LINE_KIND} {niRow}"),
                        uniqueIdentifier = true,
                    ),
                ),
                rule(RuleAction.Attribute(WellKnownIds.P60_ATTR_TYPE_NAME, RuleValue.Template("{$EMPLOYMENT}"))),
                rule(RuleAction.Attribute(WellKnownIds.P60_LINE_ATTR_TYPE_NAME, RuleValue.Template("{$LINE_KIND}"))),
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
                    contentMatchRules = listOf(Condition(PdfLineConfig.TEXT, ConditionOp.MATCHES, P60_TITLE)),
                    crossSourceReconcileWindow = SettlementWindow.Elapsed(QIF_STATEMENT_RECONCILE_WINDOW_SECONDS),
                    placeholderReconcileWindow = STATEMENT_PLACEHOLDER_WINDOW,
                    pdfLines = PdfLineConfig(lineRules),
                ),
            createdAt = now,
            updatedAt = now,
        )
    }
}
