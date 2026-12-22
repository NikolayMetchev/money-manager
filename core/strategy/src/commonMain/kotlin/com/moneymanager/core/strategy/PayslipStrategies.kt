package com.moneymanager.core.strategy

import kotlinx.serialization.json.JsonPrimitive

private const val MONEY = """-?[\d,]+ ?\. ?\d\d-?"""
private const val DATE = """(?:\d{1,2}/\d{1,2}/\d{2,4}|\d{1,2} ?[A-Za-z]{3,9} ?\d{2,4})"""
private const val LABEL = """[A-Za-z](?:(?! {2}).)*?"""
private const val DEDUCTION =
    """(?i:(?!Employer|Er )(?:Tax|PAYE|N\.?I\.?C?|NI[A-Z]?EE|National Insurance|""" +
        """(?:Employee(?:s|'s)? )?(?:(?! {2}).)*?Pension|Ret(?:irement)? Plan|AVC|Student Loan|Postgraduate Loan)(?!\w))"""
private const val EMPLOYER_CONTRIBUTION =
    """(?i:(?:Employers?(?:'s)?|ER-?|Er )[^\d]*?(?:NI|NIC|National Insurance|Pension|Pens|Contribution|Benefit)[^\d]*)"""
private const val BENEFIT = """(?i:$LABEL Benefit)"""

private fun capturePay(
    pattern: String,
    kind: String? = null,
    condition: String = "",
    row: String = "new",
): String {
    val readKind = kind?.let { """, "set": { "kind": "$it" }""" }.orEmpty()
    return """{ $condition "then": { "capture": ${JsonPrimitive(pattern)}, "row": "$row"$readKind } }"""
}

private const val OLDER_PAYROLL =
    """"if": [{ "value": "{olderPayroll}", "blank": false }],"""

private const val AFTER_OLDER_NET =
    """"if": [{ "value": "{olderPayroll}", "blank": false }, { "value": "{netHeading}", "blank": false },
      { "value": "{netFound}", "blank": true }],"""

private const val AFTER_ITEMS =
    """"if": [{ "value": "{ended}", "blank": false }, { "value": "{netFound}", "blank": true }],"""

private const val IN_ITEMS =
    """"if": [{ "value": "{items}", "blank": false }, { "value": "{ended}", "blank": true }],"""

private fun payLine(
    name: String,
    value: String,
    figure: String? = null,
): String {
    val detail =
        figure?.let { """, "figure": { "subject": "{employer} #{employee}", "figure": "$it" }""" }.orEmpty()
    return """{ "is": "claimed", "account": { "name": "$name" }, "asset": { "currency": "GBP" },
                 "amount": "$value", "description": "{item}" $detail }"""
}

private fun payTime(yearToDate: Boolean = false): String {
    val start = if (yearToDate) """, "yearStart": "04-06"""" else ""
    return """{ "read": "{payDate}", "formats": ["dd/MM/yyyy","dd/MM/yy","d/M/yyyy","d/M/yy","ddMMMyy","d MMM yyyy","d MMM yy"]$start }"""
}

private fun payTotal(
    figure: String,
    account: String,
    amount: String,
    yearToDate: Boolean = false,
): String =
    """{ "is": "total", "account": { "name": "$account" }, "asset": { "currency": "GBP" }, "amount": "$amount",
        "figure": { "subject": "{employer} #{employee}", "figure": "$figure" },
        "period": { "from": ${payTime(yearToDate)}, "to": ${payTime()} } }"""

/**
 * UK payslips, in the layouts that payrolls print. What an employer pays on top follows its "Employer's Contributions"
 * heading, or starts with "Employer NI" where there is none. The "Employer's NI" beside that heading, printed under the
 * employee's, is the year's so far: it isn't part of this payday.
 */
internal val UK_PAYSLIP_PDF =
    """
    {
      "name": "UK Payslips",
      "recognise": { "kind": "pdf", "columns": ["employer", "employee", "payDate"],
        "if": [{ "value": "{kind}", "is": "net" }, { "value": "{kind}", "is": "earning" }] },
      "text": [
        ${capturePay("""(?i)(?<olderPayroll>\bTax +Period) *:? *\d*.*\bName:""", row = "every")},
        ${capturePay("""(?i)(?<olderPayroll>\bDate *:?).*\bNumber *:""", row = "every")},
        ${capturePay(
        """^(?<payDate>$DATE)\b""",
        row = "every",
        condition = """"if": [{ "value": "{payDateFollows}", "blank": false }, { "value": "{payDate}", "blank": true }],""",
    )},
        ${capturePay("""(?i)(?<payDateFollows>\bPay(?:ment)? +(?:Day|Date)|Payroll +Date) *:?\s*$""", row = "every")},
        ${capturePay("""(?i)\b(?<payDaySplit>Pay)\s*$""", row = "every")},
        ${capturePay(
        """(?i)\bDay +(?<payDate>$DATE)\b""",
        row = "every",
        condition = """"if": [{ "value": "{payDaySplit}", "blank": false }, { "value": "{items}", "blank": true }],""",
    )},
        ${capturePay(
        """^\W*0*(?<employee>\d{3,10})(?: {2,}[^\d]*)?\s*$""",
        row = "every",
        condition = """"if": [{ "value": "{employee}", "blank": true }, { "value": "{items}", "blank": true }],""",
    )},
        ${capturePay("""\b(?<processLayout>Process +Date)\b.*\bN\.?I\.? +Number\b""", row = "every")},
        ${capturePay(
        """^\W*0*(?<employee>\d+) {2,}\S.*? {2,}(?<payDate>$DATE)\b""",
        row = "every",
        condition = """"if": [{ "value": "{processLayout}", "blank": false }],""",
    )},
        ${capturePay(
        """(?:\b(?i:Pay(?:ment)? +(?:Day|Date)|Payroll +Date|Payment +Advice)|(?:^| {2})Date) *:? +(?<payDate>$DATE)\b""",
        row = "every",
    )},
        ${capturePay("""^\W*0*(?<employee>\d+) {2,}.*?\b(?:Pay +Day|Payroll +Date *:?) +$DATE\b""", row = "every")},
        ${capturePay("""^\W*0*(?<employee>\d+) {2,}.*? {2,}(?<payDate>$DATE)(?: {2,}[A-Z]{2}\d{6}[A-Z])?\s*$""", row = "every")},
        ${capturePay("""^\W*0*(?<employee>\d+) {2,}(?:Mr|Mrs|Ms|Miss|Dr)\.? +.*? {2,}(?<payDate>$DATE)\s*$""", row = "every")},
        ${capturePay(
        """(?:\b(?i:Emp(?:loyee)?\.? *(?:No|Number|Ref)|Payroll +(?:No|Number))\.?|(?:^| {2})Number *:) *:? *0*(?<employee>\d+)\b""",
        row = "every",
    )},
        ${capturePay("""^\W*(?<employer>[A-Za-z][\w&'.-]*(?: {1,4}[\w&'.()-]+)*? (?i:Limited|Ltd\.?|LLP|PLC))(?: {2,}|$)""", row = "every")},
        ${capturePay("""^\s*(?<employer>\S.*?) {2,}Tax +(?<periodKind>Week|Month) +(?<period>\d+)\b""", row = "every")},
        ${capturePay(
        """ {2,}(?<employer>[A-Za-z][\w&'.-]*(?: {1,4}[\w&'.()-]+)*? (?i:Limited|Ltd\.?|LLP|PLC))\s*[|)]?\s*$""",
        row = "every",
        condition = """"if": [{ "value": "{employer}", "blank": true }, { "value": "{items}", "blank": true }],""",
    )},
        ${capturePay("""\b(?:Tax +Period|(?:Month|Week) No) *:? +0*(?<period>\d+)\b""", row = "every")},
        ${capturePay("""\b(?<items>(?:Earnings|Payments?|Rate|Amount))\b.*\bDeductions\b""", row = "every")},
        ${capturePay("""(?i)^\W*(?<items>Payments?|Salary)\b""", row = "every", condition = OLDER_PAYROLL)},
        ${capturePay(
        """^(?<ended>(?i:Total +(?:Earnings|Payments)|Payments? +Total|This Period|Running +Totals?|Tax Year to Date))\b""",
        row = "every",
    )},
        ${capturePay(
        """(?i)\b(?<ended>Total +Deductions|Tax Year to Date)\b""",
        row = "every",
        condition = """"if": [{ "value": "{items}", "blank": false }],""",
    )},
        ${capturePay("""^(?<item>$DEDUCTION(?:(?! {2}).)*?) {2,}(?<amount>$MONEY)\s*[|)]?\s*$""", "deduction", IN_ITEMS)},
        ${capturePay(
        """^\s*(?<item>(?!$DEDUCTION|$EMPLOYER_CONTRIBUTION|$BENEFIT|Gross Taxable|Taxable Pay|Total )$LABEL) {2,}(?:(?:['‘]?[\d,]+\.\d{2,4}) {2,}){0,2}(?<amount>$MONEY)(?: {2,}(?:$LABEL) {2,}$MONEY)?\s*[|)]?\s*$""",
        "earning",
        IN_ITEMS,
    )},
        ${capturePay(
        """^(?<pendingEarning>(?!$DEDUCTION)$LABEL) {2,}$DEDUCTION(?:(?! {2}).)*? {2,}$MONEY$""",
        condition = IN_ITEMS,
        row = "every",
    )},
        { "if": [{ "value": "{items}", "blank": false }, { "value": "{ended}", "blank": true }, { "value": "{pendingEarning}", "blank": false },
                 { "value": "{pendingEarning}", "matches": "(?i)benefit", "not": true }],
          "then": { "capture": ${JsonPrimitive("""^(?<amount>$MONEY)$""")}, "row": "new", "set": { "kind": "earning", "item": "{pendingEarning}" } } },
        { "if": [{ "value": "{items}", "blank": false }, { "value": "{ended}", "blank": true }, { "value": "{pendingEarning}", "matches": "(?i)benefit" }],
          "then": { "capture": ${JsonPrimitive("""^(?<amount>$MONEY)$""")}, "row": "new", "set": { "kind": "employer contribution", "item": "{pendingEarning}" } } },
        ${capturePay("""^(?<item>$BENEFIT) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""", "employer contribution", IN_ITEMS)},
        ${capturePay("""^.*?$MONEY {2,}(?<item>$EMPLOYER_CONTRIBUTION) {2,}(?<amount>$MONEY)$""", "employer contribution", IN_ITEMS)},
        ${capturePay("""^\S.*? {2,}(?<item>$DEDUCTION(?:(?! {2}).)*?) {2,}(?<amount>$MONEY)\s*[|)]?\s*$""", "deduction", IN_ITEMS)},
        ${capturePay("""^0[.,]00 {2,}(?<item>(?!$DEDUCTION)$LABEL) {2,}(?<amount>$MONEY)$""", "other deduction", IN_ITEMS)},
        ${capturePay("""^(?:Gross Taxable|Taxable Pay) {2,}(?<amount>$MONEY)$""", "taxable", IN_ITEMS)},
        ${capturePay(
        """^Gross for Tax {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
        "taxable",
        """"if": [{ "value": "{processLayout}", "blank": false }, { "value": "{ended}", "blank": false }],""",
    )},
        ${capturePay("""^(?:Total +(?:Earnings|Payments)|Payments? +Total) +(?<amount>$MONEY)(?: {2,}.*)?$""", "gross")},
        ${capturePay("""^(?:Total +Deductions|Deduction +Total) +(?<amount>$MONEY)$""", "total deductions")},
        ${capturePay(
        """(?i)(?:^| {2,}|[|] *)(?:Amount Paid|Net Pay) {2,}(?<amount>$MONEY)\s*[|)]?\s*$""",
        "net",
        """"if": [{ "value": "{netFound}", "blank": true }, { "value": "{ended}", "blank": false }],""",
    )},
        ${capturePay(
        """(?i)(?:^| {2,}|[|] *)(?:Amount Paid|Net Pay) {2,}(?<netFound>$MONEY)\s*[|)]?\s*$""",
        row = "every",
        condition = """"if": [{ "value": "{ended}", "blank": false }],""",
    )},
        ${capturePay(
        """^(?<amount>$MONEY)$""",
        condition = """"if": [{ "value": "{processLayout}", "blank": false }, { "value": "{ended}", "blank": false }],""",
    )},
        ${capturePay("""^Net Pay$""", "net", """"if": [{ "value": "{processLayout}", "blank": false }],""", row = "same")},
        ${capturePay("""^(?<netHeading>(?i:Net Pay|Amount Paid))$""", row = "every", condition = AFTER_ITEMS)},
        ${capturePay("""^(?<netHeading>(?i:Net Pay))$""", row = "every", condition = OLDER_PAYROLL)},
        ${capturePay(
        """^(?<amount>$MONEY)(?: {2,}(?i:Total Deductions) {2,}$MONEY)\s*$""",
        "net",
        AFTER_OLDER_NET,
    )},
        ${capturePay(
        """^(?<netFound>$MONEY)(?: {2,}(?i:Total Deductions) {2,}$MONEY)\s*$""",
        row = "every",
        condition = AFTER_OLDER_NET,
    )},
        ${capturePay(
        """^(?<amount>$MONEY)$""",
        "net",
        """"if": [{ "value": "{netHeading}", "blank": false }, { "value": "{netFound}", "blank": true }],""",
    )},
        ${capturePay("""^(?<netFound>$MONEY)$""", row = "every", condition = """"if": [{ "value": "{netHeading}", "blank": false }],""")},
        ${capturePay(
        """^(?<item>Employer NI|Er Pension) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
        "employer contribution",
        """"if": [{ "value": "{processLayout}", "blank": false }, { "value": "{ended}", "blank": false }],""",
    )},
        ${capturePay("""^(?<running>Running +Totals?|Tax Year to Date|Summary To-date)\b""", row = "every")},
        ${capturePay("""^(?<runningEnd>B/forward|This Employment|Previous Employment)\b""", row = "every")},
        ${capturePay(
        """^(?:Gross Pay|Total Gross Pay TD) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
        "gross ytd",
        """"if": [{ "value": "{running}", "blank": false }, { "value": "{runningEnd}", "blank": true }],""",
    )},
        ${capturePay(
        """^(?:Gross Taxable|Taxable Pay|Gross for Tax TD) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
        "taxable ytd",
        """"if": [{ "value": "{running}", "blank": false }, { "value": "{runningEnd}", "blank": true }],""",
    )},
        ${capturePay(
        """^(?:Tax|Tax Paid TD|PAYE Tax) {2,}(?<amount>$MONEY)(?: {2,}.*)?$""",
        "tax ytd",
        """"if": [{ "value": "{running}", "blank": false }, { "value": "{runningEnd}", "blank": true }],""",
    )},
        ${capturePay("""\b(?<contributions>Employer(?:'s|s)? +Contributions)\b""", row = "every")},
        ${capturePay(
        """^(?<contributions>Employer NI)(?: ?\((?i:category) [A-Z]\))? {2,}$MONEY$""",
        row = "every",
        condition = """"if": [{ "value": "{processLayout}", "blank": true }, { "value": "{ended}", "blank": false }],""",
    )},
        ${capturePay(
        """^(?<item>(?!Employer's NI {2,})$EMPLOYER_CONTRIBUTION|(?i:I?NI \(Category [A-Z]\))) {2,}(?<amount>$MONEY)$""",
        "employer contribution",
        """"if": [{ "value": "{contributions}", "blank": false }],""",
    )}
      ],
      "rules": [
        { "then": {
            "record": "{employer} #{employee} {payDate}",
            "time": ${payTime()},
            "description": "Payslip {employer}",
            "identifiers": { "Payslip": "{employer} #{employee} {payDate}" },
            "attributes": { "Employment": "{employer} #{employee}", "Pay period": ["{periodKind} {period}","{period}"] },
            "set": { "signed": { "read": "{amount}", "cases": [{ "matches": "^([\\d,]+) ?\\. ?(\\d\\d)-$", "gives": "-$1.$2" }, { "matches": "^(-?[\\d,]+) ?\\. ?(\\d\\d)$", "gives": "$1.$2" }, { "matches": "^(.*)$", "gives": "$1" }] } }
        } },
        { "if": [{ "value": "{kind}", "blank": true }], "then": { "skip": "No printed item label" } },
        { "if": [{ "value": "{signed}", "matches": "^[-+]?0+(?:\\.0+)?$" }], "then": { "skip": "Moves nothing" } },
        { "if": [{ "value": "{kind}", "is": "earning" }, { "value": "{signed}", "sign": "+" }],
          "then": { "lines": { "employer": ${payLine("{employer}", "-{signed}", "Gross pay")} } } },
        { "if": [{ "value": "{kind}", "is": "earning" }, { "value": "{signed}", "sign": "-" },
                 { "value": "{item}", "matches": "(?i)^SS-|salary (?:sacrifice|exchange)" }],
          "then": { "set": { "refund": { "read": "{signed}", "cases": [{ "matches": "^-(.+)$", "gives": "$1" }] } },
            "lines": { "pension": ${payLine("Pension", "{refund}", "Gross pay")} } } },
        { "if": [{ "value": "{kind}", "is": "earning" }, { "value": "{signed}", "sign": "-" },
                 { "value": "{item}", "matches": "(?i)^SS-|salary (?:sacrifice|exchange)", "not": true }],
          "then": { "set": { "refund": { "read": "{signed}", "cases": [{ "matches": "^-(.+)$", "gives": "$1" }] } },
            "lines": { "employer": ${payLine("{employer}", "{refund}", "Gross pay")} } } },
        { "if": [{ "value": "{kind}", "is": "deduction" }, { "value": "{item}", "matches": "(?i)tax|PAYE" }],
          "then": { "lines": { "hmrc": ${payLine("HMRC", "{signed}", "Income tax")} } } },
        { "if": [{ "value": "{kind}", "is": "deduction" }, { "value": "{item}", "matches": "(?i)^N\\.?I\\.?C?\\b|^NI[A-Z]?EE\\b|National Insurance" }],
          "then": { "lines": { "hmrc": ${payLine("HMRC", "{signed}", "National Insurance")} } } },
        { "if": [{ "value": "{kind}", "is": "deduction" }, { "value": "{item}", "matches": "(?i)^Student Loan" }],
          "then": { "lines": { "hmrc": ${payLine("HMRC", "{signed}", "Student loan")} } } },
        { "if": [{ "value": "{kind}", "is": "deduction" }, { "value": "{item}", "matches": "(?i)^Postgraduate Loan" }],
          "then": { "lines": { "hmrc": ${payLine("HMRC", "{signed}", "Postgraduate loan")} } } },
        { "if": [{ "value": "{kind}", "is": "deduction" },
                 { "value": "{item}", "matches": "(?i)tax|PAYE|^N\\.?I\\.?C?\\b|^NI[A-Z]?EE\\b|National Insurance|Student Loan|Postgraduate Loan" }],
          "then": { "lines": { "hmrc": ${payLine("HMRC", "{signed}")} } } },
        { "if": [{ "value": "{kind}", "is": "deduction" },
                 { "value": "{item}", "matches": "(?i)pension|pens|AVC|ret(?:irement)? plan" }],
          "then": { "lines": { "pension": ${payLine("Pension", "{signed}")} } } },
        { "if": [{ "value": "{kind}", "is": "other deduction" }],
          "then": { "lines": { "other deduction": ${payLine("{item}", "{signed}")} } } },
        { "if": [{ "value": "{kind}", "is": "net" }],
          "then": { "lines": { "net": { "is": "claimed", "asset": { "currency": "GBP" }, "amount": "{signed}" } } } },
        { "if": [{ "value": "{kind}", "is": "gross" }],
          "then": { "lines": { "gross": ${payTotal("Gross pay", "{employer}", "-{signed}")} } } },
        { "if": [{ "value": "{kind}", "is": "taxable" }],
          "then": { "lines": { "taxable": ${payTotal("Taxable pay", "{employer}", "-{signed}")} } } },
        { "if": [{ "value": "{kind}", "is": "taxable ytd" }],
          "then": { "lines": { "taxable ytd": ${payTotal("Taxable pay", "{employer}", "-{signed}", true)} } } },
        { "if": [{ "value": "{kind}", "is": "gross ytd" }],
          "then": { "lines": { "gross ytd": ${payTotal("Gross pay", "{employer}", "-{signed}", true)} } } },
        { "if": [{ "value": "{kind}", "is": "tax ytd" }],
          "then": { "lines": { "tax ytd": ${payTotal("Income tax", "HMRC", "{signed}", true)} } } },
        { "if": [{ "value": "{kind}", "is": "total deductions" }], "then": { "skip": "Printed subtotal" } },
        { "if": [{ "value": "{kind}", "is": "employer contribution" }],
          "then": { "lines": { "employer": ${payLine("{employer}", "-{signed}")} } } },
        { "if": [{ "value": "{kind}", "is": "employer contribution" }, { "value": "{item}", "matches": "(?i)NI\\b|National Insurance|NIC" }],
          "then": { "lines": { "hmrc": ${payLine("HMRC", "{signed}", "Employer NI")} } } },
        { "if": [{ "value": "{kind}", "is": "employer contribution" }, { "value": "{item}", "matches": "(?i)pension|pens|AVC|retirement" }],
          "then": { "lines": { "pension": ${payLine("Pension", "{signed}", "Employer pension")} } } },
        { "if": [{ "value": "{kind}", "is": "employer contribution" }, { "value": "{item}", "matches": "(?i)benefit" }],
          "then": { "lines": { "benefit": ${payLine("{item}", "{signed}")} } } }
      ]
    }
    """
