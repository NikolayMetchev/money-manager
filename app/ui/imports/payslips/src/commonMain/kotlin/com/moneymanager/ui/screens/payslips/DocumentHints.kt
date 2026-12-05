package com.moneymanager.ui.screens.payslips

import com.moneymanager.domain.model.csv.PdfTextLine
import kotlinx.datetime.LocalDate

/** Which document a PDF's text looks like. */
enum class DocumentKind { PAYSLIP, P60 }

/**
 * What can be read from a PDF's text lines, however badly an OCR read them: the form starts from these, and prefills
 * from the payslips and P60s around them. Anything the text doesn't say is null, and the person fills it in.
 *
 * @property employment `<employer> #<employee number>` of a known employment the text names.
 * @property taxYear The year a tax year starts in (2024 for 2024-25), from a P60.
 */
data class DocumentHints(
    val kind: DocumentKind?,
    val payDate: LocalDate?,
    val taxYear: Int?,
    val employment: String?,
)

private val P60_TITLE = Regex("""P60\s+End\s+of\s+Year""", RegexOption.IGNORE_CASE)
private val PAY_DAY_LABEL = Regex("""Pay\s*Day""", RegexOption.IGNORE_CASE)

// A date as a payslip prints it (dd/MM/yyyy), or as an OCR may leave it: other separators, stray spaces inside.
private val DATE =
    Regex("""(?<![\d/.\-])(\d\s?\d)\s*[/.\-]\s*(\d\s?\d)\s*[/.\-]\s*(20\d\d|19\d\d)(?!\d)""")

private val P60_YEARS = Regex("""P60\s+End\s+of\s+Year\s+Certificate\s+(\d{4})\s*[-/]\s*\d\d""", RegexOption.IGNORE_CASE)
private val TAX_YEAR_TO = Regex("""Tax\s+Year\s+to\s+\d+\s+April\s+(\d{4})""", RegexOption.IGNORE_CASE)
private val ANY_TAX_YEAR = Regex("""(?<!\d)(20\d\d)\s*[-/]\s*(\d\d)(?!\d)""")

/**
 * Reads [lines] for the document kind, the pay day or tax year and the employment, knowing [employments] (each
 * `<employer> #<employee number>`).
 */
fun documentHints(
    lines: List<PdfTextLine>,
    employments: Collection<String>,
): DocumentHints {
    val texts = lines.map { it.text }
    val whole = texts.joinToString("\n")
    val kind =
        when {
            P60_TITLE.containsMatchIn(whole) -> DocumentKind.P60
            PAY_DAY_LABEL.containsMatchIn(whole) -> DocumentKind.PAYSLIP
            else -> null
        }
    return DocumentHints(
        kind = kind,
        payDate = if (kind == DocumentKind.P60) null else payDateIn(texts),
        taxYear = if (kind == DocumentKind.PAYSLIP) null else taxYearIn(whole),
        employment = employmentIn(whole, employments),
    )
}

// The date on a "Pay Day" line first (the payslip's own, not the period's start or an address's), then any date at all.
private fun payDateIn(texts: List<String>): LocalDate? {
    val labelled = texts.filter { PAY_DAY_LABEL.containsMatchIn(it) }.firstNotNullOfOrNull { datesIn(it).firstOrNull() }
    return labelled ?: texts.firstNotNullOfOrNull { datesIn(it).firstOrNull() }
}

internal fun datesIn(text: String): List<LocalDate> =
    DATE
        .findAll(text)
        .mapNotNull { match ->
            val [day, month, year] = match.destructured.toList().map { part -> part.filter(Char::isDigit) }
            runCatching { LocalDate(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()
        }.toList()

private fun taxYearIn(text: String): Int? =
    P60_YEARS
        .find(text)
        ?.groupValues
        ?.get(1)
        ?.toInt()
        ?: TAX_YEAR_TO
            .find(text)
            ?.groupValues
            ?.get(1)
            ?.toInt()
            ?.minus(1)
        ?: ANY_TAX_YEAR.findAll(text).firstNotNullOfOrNull { match ->
            val start = match.groupValues[1].toInt()
            start.takeIf { (it + 1) % CENTURY == match.groupValues[2].toInt() }
        }

private fun normalised(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

// A known employment whose employee number, else whose employer name, the text carries; the only one it names.
private fun employmentIn(
    text: String,
    employments: Collection<String>,
): String? {
    val flat = normalised(text)
    val byNumber =
        employments.filter { employment ->
            val number = splitEmployment(employment).second
            number.length >= MIN_EMPLOYEE_NUMBER_LENGTH && Regex("""(?<!\d)${Regex.escape(number)}(?!\d)""").containsMatchIn(text)
        }
    if (byNumber.size == 1) return byNumber.single()
    val byEmployer =
        (byNumber.ifEmpty { employments }).filter { employment ->
            val employer = normalised(splitEmployment(employment).first)
            employer.length >= MIN_EMPLOYER_LENGTH && employer in flat
        }
    return byEmployer.singleOrNull()
}

private const val MIN_EMPLOYEE_NUMBER_LENGTH = 3
private const val MIN_EMPLOYER_LENGTH = 3
private const val CENTURY = 100
