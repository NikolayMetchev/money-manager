package com.moneymanager.builtin

import com.moneymanager.domain.model.rules.AssetPart
import com.moneymanager.domain.model.rules.Case
import com.moneymanager.domain.model.rules.Condition
import com.moneymanager.domain.model.rules.FigurePart
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.LineIs
import com.moneymanager.domain.model.rules.LinePart
import com.moneymanager.domain.model.rules.PeriodPart
import com.moneymanager.domain.model.rules.Recognise
import com.moneymanager.domain.model.rules.RecordKey
import com.moneymanager.domain.model.rules.Rule
import com.moneymanager.domain.model.rules.Strategy
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.domain.model.rules.Then
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.firstOf
import com.moneymanager.domain.model.rules.named
import com.moneymanager.domain.model.rules.text

private const val P60_MONEY = """-?[\d,]+ ?[.,] ?\d\d"""
private const val P60_PAIR = """^{pay} {3,}{tax}(?: {3,}\d+)?\s*$"""
private const val P60_NI_BANDS = """\d+ {2,}\d+ {2,}\d+(?: {2,}\d+)? {2,}(?:$P60_MONEY {2,})?"""
private const val P60_NI_EARNINGS =
    """(?<niLower>\d+) {2,}(?<niPrimary>\d+) {2,}(?<niUpper>\d+)(?: {2,}\d+)? {2,}(?:$P60_MONEY {2,})?"""
private const val P60_EMPLOYER =
    """(?i)(?:^|(?<= {5}))(?<employer>[A-Z0-9][^ |\[\]]*(?: {1,4}[^ |\[\]]+)*?""" +
        """ {1,4}(?:LTD|LIMITED|PLC|LLP)\.?)(?= {5,}|\s*$)"""

private fun present(field: String) = Condition(value = text("{$field}"), blank = false)

private fun absent(field: String) = Condition(value = text("{$field}"), blank = true)

private fun p60Capture(
    pattern: String,
    kind: String? = null,
    vararg conditions: Condition,
): Rule =
    Rule(
        conditions = conditions.toList(),
        then =
            Then(
                capture = pattern,
                row = if (kind == null) TextRow.EVERY else TextRow.NEW,
                set = kind?.let { mapOf("kind" to text(it)) }.orEmpty(),
            ),
    )

private fun p60Totals(
    pattern: String,
    vararg conditions: Condition,
): List<Rule> {
    val unread = conditions.toList() + absent("totalRead")
    val pay = pattern.replace("{pay}", "(?<amount>$P60_MONEY)").replace("{tax}", P60_MONEY)
    val tax = pattern.replace("{pay}", P60_MONEY).replace("{tax}", "(?<amount>$P60_MONEY)")
    val both =
        pattern
            .replace("{pay}", P60_MONEY)
            .replace("{tax}", P60_MONEY)
            .removePrefix("^")
            .removeSuffix("$")
    return listOf(
        p60Capture(pay, "Taxable pay", *unread.toTypedArray()),
        p60Capture(tax, "Income tax", *unread.toTypedArray()),
        p60Capture("(?<totalRead>$both)", null, *unread.toTypedArray()),
    )
}

private fun p60Time(start: Boolean = false) =
    Value.Time(
        read = text("5 April {endYear}"),
        formats = listOf("d MMMM yyyy"),
        yearStart = if (start) "04-06" else null,
    )

private fun p60Total(
    figure: String,
    account: String,
    amount: String,
): LinePart =
    LinePart(
        standing = LineIs.TOTAL,
        account = named(account),
        asset = AssetPart(currency = text("GBP")),
        amount = text(amount),
        figures = listOf(FigurePart(subject = text("{employer} #{employee}"), figure = text(figure))),
        period = PeriodPart(from = p60Time(true), to = p60Time()),
    )

internal val UK_P60_PDF: Strategy
    get() =
        Strategy(
            name = "UK P60",
            recognise =
                Recognise(
                    kind = FileKind.PDF,
                    columns = listOf("title", "employer", "employee"),
                    conditions =
                        listOf(
                            Condition(value = text("{endYear}"), blank = false),
                            Condition(value = text("{kind}"), isAny = listOf(text("Taxable pay"))),
                            Condition(value = text("{kind}"), isAny = listOf(text("Income tax"))),
                        ),
                ),
            text =
                listOf(
                    p60Capture("""(?i)(?<title>^\W*P60\b.{0,60}\b(?:End|Certificate)\b|\bEnd\b.{0,12}\bYear\b.{0,4}\bCertificate\b)"""),
                    Rule(
                        then =
                            Then(
                                capture = """(?i)P60.{0,70}\b(?<century>20)\d\d *- *(?<yearSuffix>\d\d)\b""",
                                row = TextRow.EVERY,
                                set = mapOf("endYear" to text("{century}{yearSuffix}")),
                            ),
                    ),
                    p60Capture("""(?i)\bTax Year to 5 April +(?<endYear>\d{4})\b"""),
                    p60Capture("""(?i)P60.{0,80}\b(?:19|20)\d{2} +to +(?<endYear>(?:19|20)\d{2})\b""", null, absent("endYear")),
                    p60Capture(""" {4,}(?<endYear>(?:19|20)\d\d)\s*$""", null, present("yearSeen"), absent("endYear")),
                    p60Capture("""(?i)(?<yearSeen>\bTax +Year|\byear +to\b|\bto +5 +April\b)"""),
                    p60Capture("""^(?!Other details\b)(?<employer>\S.*?)\s*$""", null, present("payeSeen"), absent("employer")),
                    p60Capture("""(?i)(?<payeSeen>^Pay ?As ?You ?Earn$|\bemployer.s full name and address\b)"""),
                    p60Capture(P60_EMPLOYER, null, absent("employer")),
                    p60Capture("""(?i)(?<addressSeen>\bname +and +add)"""),
                    p60Capture(
                        """(?:\b[A-Z]{2}(?: *\d\d){3} *[A-Z] {2,}|^Employee Works/Payroll Number {2,})0*(?<employee>\d+)(?:/\S+)?$""",
                    ),
                    p60Capture("""(?i)^Payroll no\.? +\d+ +/ +[0oO]*(?<employee>\d+)\b"""),
                    p60Capture(
                        """[|\[_] *[0oO]*(?<employee>[1-9]\d*)(?:/[A-Z0-9]+)? *[|\]]?\s*$""",
                        null,
                        present("worksSeen"),
                        absent("employee"),
                    ),
                    p60Capture(""" {3,}[0oO]*(?<employee>[1-9]\d*) {3,}\(\d+\)\s*$""", null, present("worksSeen"), absent("employee")),
                    p60Capture("""(?i)(?<worksSeen>works ?/ ?payroll number)"""),
                    p60Capture("""(?i)^Final Tax Code {2,}(?<taxCode>\S+)(?: +(?<taxBasis>[WM]1|X))?$"""),
                    p60Capture(
                        """(?:^|.* {2,})(?<taxCode>[SC]?(?:K\d{1,4}|\d{1,4}[A-Z]|BR|D[0-2]|NT|0T))(?: ?(?<taxBasis>[WM]1|X))?\s*$""",
                        null,
                        present("taxCodeFollows"),
                        absent("taxCode"),
                    ),
                    p60Capture("""(?i)(?<taxCodeFollows>\bFinal Tax Code\b)"""),
                    p60Capture(
                        """^(?:(?<niLetter>[A-Z]) {2,})?$P60_NI_EARNINGS(?<amount>$P60_MONEY)\b""",
                        "National Insurance",
                        absent("niRead"),
                    ),
                    p60Capture("""^(?<niRead>(?:[A-Z] {2,})?$P60_NI_BANDS$P60_MONEY)\b""", null, absent("niRead")),
                ) +
                    p60Totals("""\bTotal for year +{pay} +{tax}\b""") +
                    listOf(
                        p60Capture("""\bTotal for year +(?<amount>$P60_MONEY)\s*$""", "Taxable pay", absent("totalRead")),
                        p60Capture("""(?<taxFollows>\bTotal for year +$P60_MONEY)\s*$""", null, absent("totalRead")),
                        p60Capture("""^(?<amount>$P60_MONEY)\s*$""", "Income tax", present("taxFollows"), absent("totalRead")),
                        p60Capture("""^(?<totalRead>$P60_MONEY)\s*$""", null, present("taxFollows"), absent("totalRead")),
                    ) +
                    p60Totals("""^{pay} +{tax}(?: {2,}\S.*)?$""", present("totalFollows")) +
                    listOf(p60Capture("""^\W*(?<totalFollows>Total for year)\W*$""")) +
                    p60Totals("""^$P60_MONEY +$P60_MONEY +$P60_MONEY +$P60_MONEY +{pay} +{tax}\s*$""") +
                    p60Totals("""^0\.00 +0\.00 +{pay} +{tax}\b""") +
                    p60Totals(P60_PAIR, present("pair2")) +
                    listOf(
                        p60Capture(
                            "(?<pair2>" + P60_PAIR.replace("{pay}", P60_MONEY).replace("{tax}", P60_MONEY) + ")",
                            null,
                            present("pair1"),
                            absent("pair2"),
                        ),
                        p60Capture(
                            "(?<pair1>" + P60_PAIR.replace("{pay}", P60_MONEY).replace("{tax}", P60_MONEY) + ")",
                            null,
                            present("niRead"),
                            absent("pair1"),
                        ),
                        p60Capture("""^Student Loan deductions {2,}(?<amount>$P60_MONEY)$""", "Student loan"),
                        p60Capture("""^Postgraduate Loan deductions {2,}(?<amount>$P60_MONEY)$""", "Postgraduate loan"),
                    ),
            rules =
                listOf(
                    Rule(
                        then =
                            Then(
                                record = RecordKey(text("{employer} #{employee} {endYear}")),
                                time = p60Time(),
                                description = text("P60 {employer}"),
                                identifiers = mapOf("P60" to text("{employer} #{employee} {endYear}")),
                                attributes =
                                    mapOf(
                                        "Employment" to text("{employer} #{employee}"),
                                        "Tax year end" to text("{endYear}"),
                                        "Tax code" to firstOf(text("{taxCode}{taxBasis}"), text("{taxCode}")),
                                        "NI category" to text("{niLetter}"),
                                        "NI earnings at the lower limit" to text("{niLower}"),
                                        "NI earnings to the primary threshold" to text("{niPrimary}"),
                                        "NI earnings to the upper limit" to text("{niUpper}"),
                                    ),
                                set =
                                    mapOf(
                                        "figure amount" to
                                            Value.Cases(
                                                read = text("{amount}"),
                                                cases = listOf(Case(matches = """^(-?[\d,]+) ?[.,] ?(\d\d)$""", gives = text("$1.$2"))),
                                            ),
                                    ),
                            ),
                    ),
                    Rule(
                        conditions =
                            listOf(
                                Condition(value = text("{endYear}"), blank = false),
                                Condition(value = text("{kind}"), isAny = listOf(text("Taxable pay"))),
                            ),
                        then = Then(lines = mapOf("pay" to p60Total("Taxable pay", "{employer}", "-{figure amount}"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("Income tax")))),
                        then = Then(lines = mapOf("tax" to p60Total("Income tax", "HMRC", "{figure amount}"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("National Insurance")))),
                        then = Then(lines = mapOf("ni" to p60Total("National Insurance", "HMRC", "{figure amount}"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("Student loan")))),
                        then = Then(lines = mapOf("student" to p60Total("Student loan", "HMRC", "{figure amount}"))),
                    ),
                    Rule(
                        conditions = listOf(Condition(value = text("{kind}"), isAny = listOf(text("Postgraduate loan")))),
                        then = Then(lines = mapOf("postgraduate" to p60Total("Postgraduate loan", "HMRC", "{figure amount}"))),
                    ),
                ),
        )
