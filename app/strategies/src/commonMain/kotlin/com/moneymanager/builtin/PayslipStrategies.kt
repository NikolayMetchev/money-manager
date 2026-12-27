package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AccountPart
import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FigurePart
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.PayPeriodPart
import com.moneymanager.domain.model.rules.PeriodPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Sign
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.described
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

private const val MONEY = """-?[\d,]+ ?\. ?\d\d-?"""
private const val DATE = """(?:\d{1,2}/\d{1,2}/\d{2,4}|\d{1,2} ?[A-Za-z]{3,9} ?\d{2,4})"""
private const val LABEL = """[A-Za-z](?:(?! {2}).)*?"""
private const val DEDUCTION =
    """(?i:(?!Employer|Er )(?:Tax|PAYE|N\.?I\.?C?|NI[A-Z]?EE|National Insurance|""" +
        """(?:Employee(?:s|'s)? )?(?:(?! {2}).)*?Pension|Ret(?:irement)? Plan|AVC|Student Loan|Postgraduate Loan)(?!\w))"""
private const val EMPLOYER_CONTRIBUTION =
    """(?i:(?:Employers?(?:'s)?|ER-?|Er )[^\d]*?(?:NI|NIC|National Insurance|Pension|Pens|Contribution|Benefit)[^\d]*|""" +
        """ER-[A-Za-z][^\d]*? Employer)"""
private const val BENEFIT = """(?i:$LABEL Benefit)"""

private fun capturePay(
    pattern: String,
    kind: String? = null,
    condition: List<Condition> = emptyList(),
    row: TextRow = TextRow.NEW,
): Rule =
    Rule(
        conditions = condition,
        then = Then(capture = pattern, row = row, set = kind?.let { mapOf("kind" to text(it)) }.orEmpty()),
    )

private val PAY_DATE_FORMATS =
    listOf("dd/MM/yyyy", "dd/MM/yy", "d/M/yyyy", "d/M/yy", "ddMMMyy", "d MMM yyyy", "d MMM yy")

private val OLDER_PAYROLL = listOf(Condition(value = text("{olderPayroll}"), blank = false))

private val AFTER_OLDER_NET =
    listOf(
        Condition(value = text("{olderPayroll}"), blank = false),
        Condition(value = text("{netHeading}"), blank = false),
        Condition(value = text("{netFound}"), blank = true),
    )

private val AFTER_ITEMS =
    listOf(
        Condition(value = text("{ended}"), blank = false),
        Condition(value = text("{netFound}"), blank = true),
    )

private val IN_ITEMS =
    listOf(
        Condition(value = text("{items}"), blank = false),
        Condition(value = text("{ended}"), blank = true),
    )

private fun payFigure(figure: Value): FigurePart = FigurePart(subject = text("{employer} #{employee}"), figure = figure)

private fun payLine(
    name: String,
    value: String,
    figure: String? = null,
): LinePart =
    LinePart(
        standing = LineIs.CLAIMED,
        account = named(name),
        asset = AssetPart(currency = text("GBP")),
        amount = text(value),
        description = text("{item}"),
        figures = listOfNotNull(figure?.let { payFigure(text(it)) }),
    )

/** The number of the [kind] of period, "month" or "week", that a payslip says it is. */
private fun numberOf(kind: String): Value =
    Value.Cases(read = text("{periodKind} {period}"), cases = listOf(Case(matches = """(?i)^$kind +(\d+)$""", gives = text("$1"))))

private fun toDateRule(
    kind: String,
    total: LinePart,
): Rule =
    Rule(
        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text(kind)))),
        then = Then(lines = mapOf(kind to total)),
    )

/** A total so far of what was given up, which is printed with either sign. */
private fun sacrificeToDate(): Rule =
    Rule(
        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("sacrifice ytd")))),
        then =
            Then(
                set =
                    mapOf(
                        "givenUp" to
                            Value.Cases(read = text("{signed}"), cases = listOf(Case(matches = "^-?(.*)$", gives = text("$1")))),
                    ),
                lines =
                    mapOf(
                        "given up" to
                            pensionTotal("Gross pay", "{givenUp}").copy(figures = listOf(payFigure(GIVEN_UP))),
                    ),
            ),
    )

private fun payTime(yearToDate: Boolean = false) =
    Value.Time(
        read = text("{payDate}"),
        formats = PAY_DATE_FORMATS,
        yearStart = if (yearToDate) "04-06" else null,
    )

private const val SACRIFICE = """(?i)^(?:SS-|salary (?:sacrifice|exchange))"""
private const val EXPENSES = """(?i)\bexpenses?\b|reimburs|\bmileage\b"""

// Words before "Pension" that don't name a provider.
private const val NOT_A_PROVIDER = """(?:Employe[er](?:'?s)?|Er|ER-?|Company|Workplace|Group|Salary (?:Sacrifice|Exchange))"""
private val PENSION_NAMES =
    listOf(
        Case(matches = """$SACRIFICE *[-:]? *(?!Pension\b)(\S.*?)(?: +Employee)?(?: +Pens(?:ion)?)?$""", gives = text("$1 Pension")),
        Case(matches = """(?i)^ER- *(?!NI\b|Pension\b)(\S.*?)(?: +Employer)?(?: +Pens(?:ion)?)?$""", gives = text("$1 Pension")),
        Case(matches = """(?i)^(?!$NOT_A_PROVIDER\b)(\S.*?) +(?:Pension|Pens)\b.*$""", gives = text("$1 Pension")),
    )

/** The pension that a line is for: the provider that its label names, else one that the payslip names, else just "Pension". */
private val PENSION_ACCOUNT: Value
    get() =
        firstOf(
            Value.Cases(read = text("{item}"), cases = PENSION_NAMES),
            Value.Cases(read = text("{provider}"), cases = listOf(Case(matches = "^(.+)$", gives = text("$1 Pension")))),
            text("Pension"),
        )

private fun pensionLine(
    value: String,
    figure: String,
): LinePart = payLine("Pension", value, figure).copy(account = described(AccountPart(name = PENSION_ACCOUNT)))

private fun pensionTotal(
    figure: String,
    amount: String,
): LinePart = payTotal(figure, "Pension", amount, true).copy(account = described(AccountPart(name = PENSION_ACCOUNT)))

/**
 * What was given up for a pension counts towards the gross pay, which it takes from, and has this figure of its own, by
 * the pension's name, so that a label that the payroll changes is still one total.
 */
private val GIVEN_UP: Value
    get() =
        Value.Cases(
            read = PENSION_ACCOUNT,
            cases =
                listOf(
                    Case(matches = "^Pension$", gives = text("Given up for a pension")),
                    Case(matches = "^(.*)$", gives = text("Given up for $1")),
                ),
        )

/** A total so far that a payroll prints in its column of them, which [kind] names for the rules. */
private fun captureToDate(
    label: String,
    kind: String,
): Rule =
    capturePay(
        """^(?:$label) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
        kind,
        listOf(
            Condition(value = text("{running}"), blank = false),
            Condition(value = text("{runningEnd}"), blank = true),
        ),
    )

private fun payTotal(
    figure: String,
    account: String,
    amount: String,
    yearToDate: Boolean = false,
): LinePart =
    LinePart(
        standing = LineIs.TOTAL,
        account = named(account),
        asset = AssetPart(currency = text("GBP")),
        amount = text(amount),
        figures = listOf(payFigure(text(figure))),
        period = PeriodPart(from = payTime(yearToDate), to = payTime()),
    )

/**
 * UK payslips, in the layouts that payrolls print. What an employer pays on top follows its "Employer's Contributions"
 * heading, or starts with "Employer NI" where there is none. The "Employer's NI" beside that heading, printed under the
 * employee's, is the year's so far: it isn't part of this payday.
 */
internal val UK_PAYSLIP_PDF: Strategy
    get() =
        Strategy(
            name = "UK Payslips",
            recognise =
                Recognise(
                    kind = FileKind.PDF,
                    columns = listOf("employer", "employee", "payDate"),
                    conditions =
                        listOf(
                            Condition(value = text("{kind}"), isAny = listOf(text("net"))),
                            Condition(value = text("{kind}"), isAny = listOf(text("earning"))),
                        ),
                ),
            text =
                listOf(
                    capturePay("""(?i)(?<olderPayroll>\bTax +Period) *:? *\d*.*\bName:""", row = TextRow.EVERY),
                    capturePay("""(?i)(?<olderPayroll>\bDate *:?).*\bNumber *:""", row = TextRow.EVERY),
                    capturePay(
                        """^(?<payDate>$DATE)\b""",
                        row = TextRow.EVERY,
                        condition =
                            listOf(
                                Condition(value = text("{payDateFollows}"), blank = false),
                                Condition(value = text("{payDate}"), blank = true),
                            ),
                    ),
                    capturePay("""(?i)(?<payDateFollows>\bPay(?:ment)? +(?:Day|Date)|Payroll +Date) *:?\s*$""", row = TextRow.EVERY),
                    capturePay("""(?i)\b(?<payDaySplit>Pay)\s*$""", row = TextRow.EVERY),
                    capturePay(
                        """(?i)\bDay +(?<payDate>$DATE)\b""",
                        row = TextRow.EVERY,
                        condition =
                            listOf(
                                Condition(value = text("{payDaySplit}"), blank = false),
                                Condition(value = text("{items}"), blank = true),
                            ),
                    ),
                    capturePay(
                        """^\W*0*(?<employee>\d{3,10})(?: {2,}[^\d]*)?\s*$""",
                        row = TextRow.EVERY,
                        condition =
                            listOf(
                                Condition(value = text("{employee}"), blank = true),
                                Condition(value = text("{items}"), blank = true),
                            ),
                    ),
                    capturePay("""\b(?<processLayout>Process +Date)\b.*\bN\.?I\.? +Number\b""", row = TextRow.EVERY),
                    capturePay(
                        """^\W*0*(?<employee>\d+) {2,}\S.*? {2,}(?<payDate>$DATE)\b""",
                        row = TextRow.EVERY,
                        condition = listOf(Condition(value = text("{processLayout}"), blank = false)),
                    ),
                    capturePay(
                        """(?:\b(?i:Pay(?:ment)? +(?:Day|Date)|Payroll +Date|Payment +Advice)|(?:^| {2})Date) *:? +(?<payDate>$DATE)\b""",
                        row = TextRow.EVERY,
                    ),
                    capturePay("""^\W*0*(?<employee>\d+) {2,}.*?\b(?:Pay +Day|Payroll +Date *:?) +$DATE\b""", row = TextRow.EVERY),
                    capturePay(
                        """^\W*0*(?<employee>\d+) {2,}.*? {2,}(?<payDate>$DATE)(?: {2,}[A-Z]{2}\d{6}[A-Z])?\s*$""",
                        row = TextRow.EVERY,
                    ),
                    capturePay(
                        """^\W*0*(?<employee>\d+) {2,}(?:Mr|Mrs|Ms|Miss|Dr)\.? +.*? {2,}(?<payDate>$DATE)\s*$""",
                        row = TextRow.EVERY,
                    ),
                    capturePay(
                        """(?:\b(?i:Emp(?:loyee)?\.? *(?:No|Number|Ref)|Payroll +(?:No|""" +
"""Number))\.?|(?:^| {2})Number *:) *:? *0*(?<employee>\d+)\b""",
                        row = TextRow.EVERY,
                    ),
                    capturePay(
                        """^\W*(?<employer>[A-Za-z][\w&'.-]*(?: {1,4}[\w&'.()-]+)*? (?i:Limited|Ltd\.?|LLP|PLC))(?: {2,}|$)""",
                        row = TextRow.EVERY,
                    ),
                    capturePay("""^\s*(?<employer>\S.*?) {2,}Tax +(?<periodKind>Week|Month) +(?<period>\d+)\b""", row = TextRow.EVERY),
                    capturePay(
                        """ {2,}(?<employer>[A-Za-z][\w&'.-]*(?: {1,4}[\w&'.()-]+)*? (?i:Limited|Ltd\.?|LLP|PLC))\s*[|)]?\s*$""",
                        row = TextRow.EVERY,
                        condition =
                            listOf(
                                Condition(value = text("{employer}"), blank = true),
                                Condition(value = text("{items}"), blank = true),
                            ),
                    ),
                    capturePay("""\b(?:Tax +Period|(?<periodKind>Month|Week) No) *:? +0*(?<period>\d+)\b""", row = TextRow.EVERY),
                    capturePay("""\b(?<items>(?:Earnings|Payments?|Rate|Amount))\b.*\bDeductions\b""", row = TextRow.EVERY),
                    capturePay("""(?i)^\W*(?<items>Payments?|Salary)\b""", row = TextRow.EVERY, condition = OLDER_PAYROLL),
                    capturePay(
                        """^(?<ended>(?i:Total +(?:Earnings|Payments)|Payments? +Total|This Period|Running +Totals?|Tax Year to Date))\b""",
                        row = TextRow.EVERY,
                    ),
                    capturePay(
                        """(?i)\b(?<ended>Total +Deductions|Tax Year to Date)\b""",
                        row = TextRow.EVERY,
                        condition = listOf(Condition(value = text("{items}"), blank = false)),
                    ),
                    capturePay(
                        """(?i)(?:^| {2})(?:SS-|salary (?:sacrifice|exchange) *[-:]? *)(?!Pension\b)""" +
                            """(?<provider>[A-Za-z](?:(?! {2}).)*?)(?: +Employee)?(?= {2}|$)""",
                        row = TextRow.EVERY,
                        condition = IN_ITEMS,
                    ),
                    capturePay(
                        """(?i)^(?<expenses>(?:(?! {2}).)*?(?:expenses?|reimburs\w*|mileage))\b(?:(?! {2}).)* {2,}""",
                        row = TextRow.EVERY,
                        condition = IN_ITEMS,
                    ),
                    capturePay("""^(?<item>$DEDUCTION(?:(?! {2}).)*?) {2,}(?<amount>$MONEY)\s*[|)]?\s*$""", "deduction", IN_ITEMS),
                    capturePay(
                        """^\s*(?<item>(?!$DEDUCTION|$EMPLOYER_CONTRIBUTION|$BENEFIT|Gross Taxable|Taxable Pay|Total )$LABEL) """ +
"""{2,}(?:(?:['‘]?[\d,]+\.\d{2,4}) {2,}){0,2}(?<amount>$MONEY)(?: {2,}(?:$LABEL) {2,}$MONEY)?\s*[|)]?\s*$""",
                        "earning",
                        IN_ITEMS,
                    ),
                    capturePay(
                        """^(?<pendingEarning>(?!$DEDUCTION)$LABEL) {2,}$DEDUCTION(?:(?! {2}).)*? {2,}$MONEY$""",
                        condition = IN_ITEMS,
                        row = TextRow.EVERY,
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{items}"), blank = false),
                                Condition(value = text("{ended}"), blank = true),
                                Condition(value = text("{pendingEarning}"), blank = false),
                                Condition(value = text("{pendingEarning}"), matches = "(?i)benefit", not = true),
                            ),
                        then =
                            Then(
                                capture = """^(?<amount>$MONEY)$""",
                                row = TextRow.NEW,
                                set = mapOf("kind" to text("earning"), "item" to text("{pendingEarning}")),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{items}"), blank = false),
                                Condition(value = text("{ended}"), blank = true),
                                Condition(value = text("{pendingEarning}"), matches = "(?i)benefit"),
                            ),
                        then =
                            Then(
                                capture = """^(?<amount>$MONEY)$""",
                                row = TextRow.NEW,
                                set = mapOf("kind" to text("employer contribution"), "item" to text("{pendingEarning}")),
                            ),
                    ),
                    capturePay("""^(?<item>$BENEFIT) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""", "employer contribution", IN_ITEMS),
                    capturePay(
                        """^.*?$MONEY {2,}(?<item>$EMPLOYER_CONTRIBUTION) {2,}(?<amount>$MONEY)$""",
                        "employer contribution",
                        IN_ITEMS,
                    ),
                    capturePay(
                        """^\S.*? {2,}(?<item>$DEDUCTION(?:(?! """ +
"""{2}).)*?) {2,}(?<amount>$MONEY)\s*[|)]?\s*$""",
                        "deduction",
                        IN_ITEMS,
                    ),
                    capturePay("""^0[.,]00 {2,}(?<item>(?!$DEDUCTION)$LABEL) {2,}(?<amount>$MONEY)$""", "other deduction", IN_ITEMS),
                    capturePay("""^(?:Gross Taxable|Taxable Pay) {2,}(?<amount>$MONEY)$""", "taxable", IN_ITEMS),
                    capturePay(
                        """^Gross for Tax {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
                        "taxable",
                        listOf(
                            Condition(value = text("{processLayout}"), blank = false),
                            Condition(value = text("{ended}"), blank = false),
                        ),
                    ),
                    capturePay("""^(?:Total +(?:Earnings|Payments)|Payments? +Total) +(?<amount>$MONEY)(?: {2,}.*)?$""", "gross"),
                    capturePay("""^(?:Total +Deductions|Deduction +Total) +(?<amount>$MONEY)$""", "total deductions"),
                    capturePay(
                        """(?i)(?:^| {2,}|[|] *)(?:Amount Paid|Net Pay) {2,}(?<amount>$MONEY)\s*[|)]?\s*$""",
                        "net",
                        listOf(
                            Condition(value = text("{netFound}"), blank = true),
                            Condition(value = text("{ended}"), blank = false),
                        ),
                    ),
                    capturePay(
                        """(?i)(?:^| {2,}|[|] *)(?:Amount Paid|Net Pay) {2,}(?<netFound>$MONEY)\s*[|)]?\s*$""",
                        row = TextRow.EVERY,
                        condition = listOf(Condition(value = text("{ended}"), blank = false)),
                    ),
                    capturePay(
                        """^(?<amount>$MONEY)$""",
                        condition =
                            listOf(
                                Condition(value = text("{processLayout}"), blank = false),
                                Condition(value = text("{ended}"), blank = false),
                            ),
                    ),
                    capturePay(
                        """^Net Pay$""",
                        "net",
                        listOf(Condition(value = text("{processLayout}"), blank = false)),
                        row = TextRow.SAME,
                    ),
                    capturePay("""^(?<netHeading>(?i:Net Pay|Amount Paid))$""", row = TextRow.EVERY, condition = AFTER_ITEMS),
                    capturePay("""^(?<netHeading>(?i:Net Pay))$""", row = TextRow.EVERY, condition = OLDER_PAYROLL),
                    capturePay(
                        """^(?<amount>$MONEY)(?: {2,}(?i:Total Deductions) {2,}$MONEY)\s*$""",
                        "net",
                        AFTER_OLDER_NET,
                    ),
                    capturePay(
                        """^(?<netFound>$MONEY)(?: {2,}(?i:Total Deductions) {2,}$MONEY)\s*$""",
                        row = TextRow.EVERY,
                        condition = AFTER_OLDER_NET,
                    ),
                    capturePay(
                        """^(?<amount>$MONEY)$""",
                        "net",
                        listOf(
                            Condition(value = text("{netHeading}"), blank = false),
                            Condition(value = text("{netFound}"), blank = true),
                        ),
                    ),
                    capturePay(
                        """^(?<netFound>$MONEY)$""",
                        row = TextRow.EVERY,
                        condition = listOf(Condition(value = text("{netHeading}"), blank = false)),
                    ),
                    capturePay(
                        """^(?<item>Employer NI|Er Pension) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
                        "employer contribution",
                        listOf(
                            Condition(value = text("{processLayout}"), blank = false),
                            Condition(value = text("{ended}"), blank = false),
                        ),
                    ),
                    capturePay("""^(?<running>Running +Totals?|Tax Year to Date|Summary To-date)\b""", row = TextRow.EVERY),
                    capturePay("""^(?<runningEnd>B/forward|This Employment|Previous Employment)\b""", row = TextRow.EVERY),
                    capturePay(
                        """^(?:Gross Pay|Total Gross Pay TD) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
                        "gross ytd",
                        listOf(
                            Condition(value = text("{running}"), blank = false),
                            Condition(value = text("{runningEnd}"), blank = true),
                        ),
                    ),
                    capturePay(
                        """^(?:Gross Taxable|Taxable Pay|Gross for Tax TD) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
                        "taxable ytd",
                        listOf(
                            Condition(value = text("{running}"), blank = false),
                            Condition(value = text("{runningEnd}"), blank = true),
                        ),
                    ),
                    capturePay(
                        """^(?:Tax|Tax Paid TD|PAYE Tax) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
                        "tax ytd",
                        listOf(
                            Condition(value = text("{running}"), blank = false),
                            Condition(value = text("{runningEnd}"), blank = true),
                        ),
                    ),
                    captureToDate("""(?:Employee(?:'s|s)? )?(?:NI|NIC|National Insurance)(?: Paid)?(?: TD| YTD)?""", "ni ytd"),
                    captureToDate(
                        """Employer's NI|Employer(?:'s|s)? (?:NI|NIC|National Insurance) (?:TD|YTD)""",
                        "employer ni ytd",
                    ),
                    captureToDate("""(?:Employee(?:'s|s)? )?Pension(?: TD| YTD)?""", "pension ytd"),
                    captureToDate("""Employer(?:'s|s)? Pension (?:TD|YTD)""", "employer pension ytd"),
                    capturePay(
                        """^(?!$DEDUCTION)(?<item>(?i:SS-|salary (?:sacrifice|exchange))(?:(?! {2}).)*?)(?i: TD| YTD)? {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
                        "sacrifice ytd",
                        listOf(
                            Condition(value = text("{running}"), blank = false),
                            Condition(value = text("{runningEnd}"), blank = true),
                        ),
                    ),
                    captureToDate("""Student Loan(?: TD| YTD)?""", "student ytd"),
                    captureToDate("""Postgraduate Loan(?: TD| YTD)?""", "postgraduate ytd"),
                    capturePay("""\b(?<contributions>Employer(?:'s|s)? +Contributions)\b""", row = TextRow.EVERY),
                    capturePay(
                        """^(?<contributions>Employer NI)(?: ?\((?i:category) [A-Z]\))? {2,}$MONEY$""",
                        row = TextRow.EVERY,
                        condition =
                            listOf(
                                Condition(value = text("{processLayout}"), blank = true),
                                Condition(value = text("{ended}"), blank = false),
                            ),
                    ),
                    capturePay(
                        """^(?<item>(?!Employer's NI {2,})$EMPLOYER_CONTRIBUTION|(?i:I?NI \(Category [A-Z]\))) {2,}(?<amount>$MONEY)$""",
                        "employer contribution",
                        listOf(Condition(value = text("{contributions}"), blank = false)),
                    ),
                ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                record = RecordKey(text("{employer} #{employee} {payDate}")),
                                time = payTime(),
                                payPeriod =
                                    PayPeriodPart(
                                        payDay = payTime(),
                                        yearStart = text("04-06"),
                                        month = numberOf("month"),
                                        week = numberOf("week"),
                                        number = text("{period}"),
                                    ),
                                description = text("Payslip {employer}"),
                                identifiers = mapOf("Payslip" to text("{employer} #{employee} {day}")),
                                attributes =
                                    mapOf(
                                        "Employment" to text("{employer} #{employee}"),
                                        "Pay period" to firstOf(text("{periodKind} {period}"), text("{period}")),
                                    ),
                                set =
                                    mapOf(
                                        "day" to payTime().copy(asDate = true),
                                        "signed" to
                                            Value.Cases(
                                                read = text("{amount}"),
                                                cases =
                                                    listOf(
                                                        Case(matches = """^([\d,]+) ?\. ?(\d\d)-$""", gives = text("-$1.$2")),
                                                        Case(matches = """^(-?[\d,]+) ?\. ?(\d\d)$""", gives = text("$1.$2")),
                                                        Case(matches = "^(.*)$", gives = text("$1")),
                                                    ),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), blank = true)),
                        then = Then(skip = text("No printed item label")),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{signed}"), matches = """^[-+]?0+(?:\.0+)?$""")),
                        then = Then(skip = text("Moves nothing")),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("earning"))),
                                Condition(value = text("{signed}"), sign = Sign.POSITIVE),
                                Condition(value = text("{item}"), matches = EXPENSES, not = true),
                            ),
                        then = Then(lines = mapOf("employer" to payLine("{employer}", "-{signed}", "Gross pay"))),
                    ),
                    Rule(
                        name = "Expenses paid back are not pay",
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("earning"))),
                                Condition(value = text("{signed}"), sign = Sign.POSITIVE),
                                Condition(value = text("{item}"), matches = EXPENSES),
                            ),
                        then = Then(lines = mapOf("employer" to payLine("{employer}", "-{signed}"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("earning"))),
                                Condition(value = text("{signed}"), sign = Sign.NEGATIVE),
                                Condition(value = text("{item}"), matches = SACRIFICE),
                            ),
                        then =
                            Then(
                                set =
                                    mapOf(
                                        "refund" to
                                            Value.Cases(
                                                read = text("{signed}"),
                                                cases = listOf(Case(matches = "^-(.+)$", gives = text("$1"))),
                                            ),
                                    ),
                                lines =
                                    mapOf(
                                        "pension" to
                                            pensionLine("{refund}", "Gross pay").let {
                                                it.copy(figures = it.figures + payFigure(GIVEN_UP))
                                            },
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("earning"))),
                                Condition(value = text("{signed}"), sign = Sign.NEGATIVE),
                                Condition(
                                    value = text("{item}"),
                                    matches = SACRIFICE,
                                    not = true,
                                ),
                            ),
                        then =
                            Then(
                                set =
                                    mapOf(
                                        "refund" to
                                            Value.Cases(
                                                read = text("{signed}"),
                                                cases = listOf(Case(matches = "^-(.+)$", gives = text("$1"))),
                                            ),
                                    ),
                                lines = mapOf("employer" to payLine("{employer}", "{refund}", "Gross pay")),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("deduction"))),
                                Condition(value = text("{item}"), matches = "(?i)tax|PAYE"),
                            ),
                        then = Then(lines = mapOf("hmrc" to payLine("HMRC", "{signed}", "Income tax"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("deduction"))),
                                Condition(
                                    value = text("{item}"),
                                    matches = """(?i)^N\.?I\.?C?\b|^NI[A-Z]?EE\b|National Insurance""",
                                ),
                            ),
                        then = Then(lines = mapOf("hmrc" to payLine("HMRC", "{signed}", "National Insurance"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("deduction"))),
                                Condition(value = text("{item}"), matches = "(?i)^Student Loan"),
                            ),
                        then = Then(lines = mapOf("hmrc" to payLine("HMRC", "{signed}", "Student loan"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("deduction"))),
                                Condition(value = text("{item}"), matches = "(?i)^Postgraduate Loan"),
                            ),
                        then = Then(lines = mapOf("hmrc" to payLine("HMRC", "{signed}", "Postgraduate loan"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("deduction"))),
                                Condition(
                                    value = text("{item}"),
                                    matches =
                                        """(?i)tax|PAYE|^N\.?I\.?C?\b|^NI[A-Z]?EE\b|National Insurance|""" +
                                            "Student Loan|Postgraduate Loan",
                                ),
                            ),
                        then = Then(lines = mapOf("hmrc" to payLine("HMRC", "{signed}"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("deduction"))),
                                Condition(value = text("{item}"), matches = "(?i)pension|pens|AVC|ret(?:irement)? plan"),
                            ),
                        then = Then(lines = mapOf("pension" to pensionLine("{signed}", "Pension"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("other deduction")))),
                        then = Then(lines = mapOf("other deduction" to payLine("{item}", "{signed}", "{item}"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("net")))),
                        then =
                            Then(
                                lines =
                                    mapOf(
                                        "net" to
                                            LinePart(
                                                standing = LineIs.CLAIMED,
                                                asset = AssetPart(currency = text("GBP")),
                                                amount = text("{signed}"),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("gross"))),
                                Condition(value = text("{expenses}"), blank = true),
                            ),
                        then = Then(lines = mapOf("gross" to payTotal("Gross pay", "{employer}", "-{signed}"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("taxable")))),
                        then = Then(lines = mapOf("taxable" to payTotal("Taxable pay", "{employer}", "-{signed}"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("taxable ytd")))),
                        then = Then(lines = mapOf("taxable ytd" to payTotal("Taxable pay", "{employer}", "-{signed}", true))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("gross ytd")))),
                        then = Then(lines = mapOf("gross ytd" to payTotal("Gross pay", "{employer}", "-{signed}", true))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("tax ytd")))),
                        then = Then(lines = mapOf("tax ytd" to payTotal("Income tax", "HMRC", "{signed}", true))),
                    ),
                    toDateRule("ni ytd", payTotal("National Insurance", "HMRC", "{signed}", true)),
                    toDateRule("employer ni ytd", payTotal("Employer NI", "HMRC", "{signed}", true)),
                    toDateRule("pension ytd", pensionTotal("Pension", "{signed}")),
                    toDateRule("employer pension ytd", pensionTotal("Employer pension", "{signed}")),
                    sacrificeToDate(),
                    toDateRule("student ytd", payTotal("Student loan", "HMRC", "{signed}", true)),
                    toDateRule("postgraduate ytd", payTotal("Postgraduate loan", "HMRC", "{signed}", true)),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("total deductions")))),
                        then = Then(skip = text("Printed subtotal")),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("employer contribution")))),
                        then = Then(lines = mapOf("employer" to payLine("{employer}", "-{signed}"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("employer contribution"))),
                                Condition(value = text("{item}"), matches = """(?i)NI\b|National Insurance|NIC"""),
                            ),
                        then = Then(lines = mapOf("hmrc" to payLine("HMRC", "{signed}", "Employer NI"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("employer contribution"))),
                                Condition(value = text("{item}"), matches = """(?i)pension|pens|AVC|retirement|^ER-(?!NI\b)"""),
                            ),
                        then = Then(lines = mapOf("pension" to pensionLine("{signed}", "Employer pension"))),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{kind}"), isAny = listOf(text("employer contribution"))),
                                Condition(value = text("{item}"), matches = "(?i)benefit"),
                            ),
                        then = Then(lines = mapOf("benefit" to payLine("{item}", "{signed}", "{item}"))),
                    ),
                ),
        )
