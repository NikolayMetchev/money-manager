package com.moneymanager.core.strategy

import kotlinx.serialization.json.JsonPrimitive

private const val P60_MONEY = """-?[\d,]+ ?[.,] ?\d\d"""
private const val P60_PAIR = """^{pay} {3,}{tax}(?: {3,}\d+)?\s*$"""
private const val P60_NI_BANDS = """\d+ {2,}\d+ {2,}\d+(?: {2,}\d+)? {2,}(?:$P60_MONEY {2,})?"""
private const val P60_EMPLOYER =
    """(?i)(?:^|(?<= {5}))(?<employer>[A-Z0-9][^ |\[\]]*(?: {1,4}[^ |\[\]]+)*?""" +
        """ {1,4}(?:LTD|LIMITED|PLC|LLP)\.?)(?= {5,}|\s*$)"""

private fun p60Condition(vararg conditions: String) =
    conditions.takeIf { it.isNotEmpty() }?.joinToString(",", """"if": [""", "],").orEmpty()

private fun present(field: String) = """{ "value": "{$field}", "blank": false }"""

private fun absent(field: String) = """{ "value": "{$field}", "blank": true }"""

private fun p60Capture(
    pattern: String,
    kind: String? = null,
    vararg conditions: String,
): String {
    val row = if (kind == null) "every" else "new"
    val set = kind?.let { """, "set": { "kind": "$it" }""" }.orEmpty()
    return """{ ${p60Condition(*conditions)} "then": { "capture": ${JsonPrimitive(pattern)}, "row": "$row"$set } }"""
}

private fun p60Totals(
    pattern: String,
    vararg conditions: String,
): String {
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
    ).joinToString(",\n")
}

private fun p60Time(start: Boolean = false): String {
    val year = if (start) """, "yearStart": "04-06"""" else ""
    return """{ "read": "5 April {endYear}", "formats": ["d MMMM yyyy"]$year }"""
}

private fun p60Total(
    figure: String,
    account: String,
    amount: String,
) = """{ "is": "total", "account": { "name": "$account" }, "asset": { "currency": "GBP" },
        "amount": "$amount", "figure": { "subject": "{employer} #{employee}", "figure": "$figure" },
        "period": { "from": ${p60Time(true)}, "to": ${p60Time()} } }"""

internal val UK_P60_PDF =
    """
    {
      "name": "UK P60",
      "recognise": { "kind": "pdf", "columns": ["title", "employer", "employee"],
         "if": [{ "value": "{endYear}", "blank": false }, { "value": "{kind}", "is": "Taxable pay" }, { "value": "{kind}", "is": "Income tax" }] },
      "text": [
        ${p60Capture("""(?i)(?<title>^\W*P60\b.{0,60}\b(?:End|Certificate)\b|\bEnd\b.{0,12}\bYear\b.{0,4}\bCertificate\b)""")},
        { "then": { "capture": ${JsonPrimitive("""(?i)P60.{0,70}\b(?<century>20)\d\d *- *(?<yearSuffix>\d\d)\b""")},
                     "row": "every", "set": { "endYear": "{century}{yearSuffix}" } } },
        ${p60Capture("""(?i)\bTax Year to 5 April +(?<endYear>\d{4})\b""")},
        ${p60Capture("""(?i)P60.{0,80}\b(?:19|20)\d{2} +to +(?<endYear>(?:19|20)\d{2})\b""", null, absent("endYear"))},
        ${p60Capture(""" {4,}(?<endYear>(?:19|20)\d\d)\s*$""", null, present("yearSeen"), absent("endYear"))},
        ${p60Capture("""(?i)(?<yearSeen>\bTax +Year|\byear +to\b|\bto +5 +April\b)""")},
        ${p60Capture("""^(?!Other details\b)(?<employer>\S.*?)\s*$""", null, present("payeSeen"), absent("employer"))},
        ${p60Capture("""(?i)(?<payeSeen>^Pay ?As ?You ?Earn$|\bemployer.s full name and address\b)""")},
        ${p60Capture(P60_EMPLOYER, null, absent("employer"))},
        ${p60Capture("""(?i)(?<addressSeen>\bname +and +add)""")},
        ${p60Capture("""(?:\b[A-Z]{2}(?: *\d\d){3} *[A-Z] {2,}|^Employee Works/Payroll Number {2,})0*(?<employee>\d+)(?:/\S+)?$""")},
        ${p60Capture("""(?i)^Payroll no\.? +\d+ +/ +[0oO]*(?<employee>\d+)\b""")},
        ${p60Capture("""[|\[_] *[0oO]*(?<employee>[1-9]\d*)(?:/[A-Z0-9]+)? *[|\]]?\s*$""", null, present("worksSeen"), absent("employee"))},
        ${p60Capture(""" {3,}[0oO]*(?<employee>[1-9]\d*) {3,}\(\d+\)\s*$""", null, present("worksSeen"), absent("employee"))},
        ${p60Capture("""(?i)(?<worksSeen>works ?/ ?payroll number)""")},
        ${p60Capture("""(?i)^Final Tax Code {2,}(?<taxCode>\S+)(?: +(?<taxBasis>[WM]1|X))?$""")},
        ${p60Capture(
        """(?:^|.* {2,})(?<taxCode>[SC]?(?:K\d{1,4}|\d{1,4}[A-Z]|BR|D[0-2]|NT|0T))(?: ?(?<taxBasis>[WM]1|X))?\s*$""",
        null,
        present("taxCodeFollows"),
        absent("taxCode"),
    )},
        ${p60Capture("""(?i)(?<taxCodeFollows>\bFinal Tax Code\b)""")},
        ${p60Capture("""^(?:(?<niLetter>[A-Z]) {2,})?$P60_NI_BANDS(?<amount>$P60_MONEY)\b""", "National Insurance", absent("niRead"))},
        ${p60Capture("""^(?<niRead>(?:[A-Z] {2,})?$P60_NI_BANDS$P60_MONEY)\b""", null, absent("niRead"))},
        ${p60Totals("""\bTotal for year +{pay} +{tax}\b""")},
        ${p60Capture("""\bTotal for year +(?<amount>$P60_MONEY)\s*$""", "Taxable pay", absent("totalRead"))},
        ${p60Capture("""(?<taxFollows>\bTotal for year +$P60_MONEY)\s*$""", null, absent("totalRead"))},
        ${p60Capture("""^(?<amount>$P60_MONEY)\s*$""", "Income tax", present("taxFollows"), absent("totalRead"))},
        ${p60Capture("""^(?<totalRead>$P60_MONEY)\s*$""", null, present("taxFollows"), absent("totalRead"))},
        ${p60Totals("""^{pay} +{tax}(?: {2,}\S.*)?$""", present("totalFollows"))},
        ${p60Capture("""^\W*(?<totalFollows>Total for year)\W*$""")},
        ${p60Totals("""^$P60_MONEY +$P60_MONEY +$P60_MONEY +$P60_MONEY +{pay} +{tax}\s*$""")},
        ${p60Totals("""^0\.00 +0\.00 +{pay} +{tax}\b""")},
        ${p60Totals(P60_PAIR, present("pair2"))},
        ${p60Capture(
        "(?<pair2>" + P60_PAIR.replace("{pay}", P60_MONEY).replace("{tax}", P60_MONEY) + ")",
        null,
        present("pair1"),
        absent("pair2"),
    )},
        ${p60Capture(
        "(?<pair1>" + P60_PAIR.replace("{pay}", P60_MONEY).replace("{tax}", P60_MONEY) + ")",
        null,
        present("niRead"),
        absent("pair1"),
    )},
        ${p60Capture("""^Student Loan deductions {2,}(?<amount>$P60_MONEY)$""", "Student loan")},
        ${p60Capture("""^Postgraduate Loan deductions {2,}(?<amount>$P60_MONEY)$""", "Postgraduate loan")}
      ],
      "rules": [
        { "then": {
          "record": "{employer} #{employee} {endYear}",
          "time": ${p60Time()},
          "description": "P60 {employer}",
          "identifiers": { "P60": "{employer} #{employee} {endYear}" },
          "attributes": { "Employment": "{employer} #{employee}", "Tax year end": "{endYear}", "Tax code": ["{taxCode}{taxBasis}","{taxCode}"], "NI category": "{niLetter}" },
          "set": { "figure amount": { "read": "{amount}", "cases": [{ "matches": "^(-?[\\d,]+) ?[.,] ?(\\d\\d)$", "gives": "$1.$2" }] } }
        } },
        { "if": [{ "value": "{endYear}", "blank": false }, { "value": "{kind}", "is": "Taxable pay" }],
          "then": { "lines": { "pay": ${p60Total("Taxable pay", "{employer}", "-{figure amount}")} } } },
        { "if": [{ "value": "{kind}", "is": "Income tax" }],
          "then": { "lines": { "tax": ${p60Total("Income tax", "HMRC", "{figure amount}")} } } },
        { "if": [{ "value": "{kind}", "is": "National Insurance" }],
          "then": { "lines": { "ni": ${p60Total("National Insurance", "HMRC", "{figure amount}")} } } },
        { "if": [{ "value": "{kind}", "is": "Student loan" }],
          "then": { "lines": { "student": ${p60Total("Student loan", "HMRC", "{figure amount}")} } } },
        { "if": [{ "value": "{kind}", "is": "Postgraduate loan" }],
          "then": { "lines": { "postgraduate": ${p60Total("Postgraduate loan", "HMRC", "{figure amount}")} } } }
      ]
    }
    """
