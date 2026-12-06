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

// Words only a payslip prints, and the labels its pay date is printed beside.
private val PAYSLIP_WORDS =
    Regex("""Pay\s*Day|Payment\s+Advice|Pay\s*slip|Tax\s+Period|\bNet\s+Pay\b""", RegexOption.IGNORE_CASE)
private val PAY_DAY_LABEL = Regex("""Pay\s*Day|Payment\s+Advice|Pay(?:ment)?\s+Date""", RegexOption.IGNORE_CASE)

// A bare `Date`, which some payslips print their pay date beside, but others a period's start or end.
private val DATE_LABEL = Regex("""\bDate\b""", RegexOption.IGNORE_CASE)

// A date as a payslip prints it (dd/MM/yyyy), or as an OCR may leave it: other separators, stray spaces inside.
private val DATE =
    Regex("""(?<![\d/.\-])(\d\s?\d)\s*[/.\-]\s*(\d\s?\d)\s*[/.\-]\s*(20\d\d|19\d\d)(?!\d)""")

// A date with a two-digit year, parted by slashes only (a sort code is parted by dashes): `24/10/14`.
private val SHORT_DATE = Regex("""(?<![\d/])(\d{1,2})/(\d{1,2})/(\d\d)(?![\d/])""")

// A day, an English month and a year, as some payrolls print it: `21DEC12`, `5 Jan 2013`.
private val NAMED_MONTH_DATE =
    Regex(
        """(?<!\d)(\d{1,2}) ?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]* ?(\d{4}|\d\d)(?!\d)""",
        RegexOption.IGNORE_CASE,
    )
private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
private const val TWO_DIGIT_YEAR_BASE = 2000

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
            PAYSLIP_WORDS.containsMatchIn(whole) -> DocumentKind.PAYSLIP
            else -> null
        }
    return DocumentHints(
        kind = kind,
        payDate = if (kind == DocumentKind.P60) null else payDateIn(texts),
        taxYear = if (kind == DocumentKind.PAYSLIP) null else taxYearIn(whole),
        employment = employmentIn(whole, employments),
    )
}

// The date on a pay date's line first (the payslip's own, not the period's start or an address's), then on a line labelled just
// `Date`, then any date at all.
private fun payDateIn(texts: List<String>): LocalDate? =
    listOf(PAY_DAY_LABEL, DATE_LABEL).firstNotNullOfOrNull { label ->
        texts.filter { label.containsMatchIn(it) }.firstNotNullOfOrNull { datesIn(it).firstOrNull() }
    } ?: texts.firstNotNullOfOrNull { datesIn(it).firstOrNull() }

// Every date in [text], in the order it prints them.
internal fun datesIn(text: String): List<LocalDate> {
    val numeric =
        (DATE.findAll(text) + SHORT_DATE.findAll(text)).map { match ->
            val [day, month, year] = match.destructured.toList().map { part -> part.filter(Char::isDigit) }
            match.range.first to dateOf(fullYear(year), month.toInt(), day.toInt())
        }
    val named =
        NAMED_MONTH_DATE.findAll(text).map { match ->
            val [day, month, year] = match.destructured
            match.range.first to dateOf(fullYear(year), MONTHS.indexOf(month.lowercase()) + 1, day.toInt())
        }
    return (numeric + named).sortedBy { it.first }.mapNotNull { it.second }.toList()
}

private fun fullYear(year: String): Int = if (year.length == 2) TWO_DIGIT_YEAR_BASE + year.toInt() else year.toInt()

private fun dateOf(
    year: Int,
    month: Int,
    day: Int,
): LocalDate? = runCatching { LocalDate(year, month, day) }.getOrNull()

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
            number.length >= MIN_EMPLOYEE_NUMBER_LENGTH && Regex("""(?<!\d)0*${Regex.escape(number)}(?!\d)""").containsMatchIn(text)
        }
    if (byNumber.size == 1) return byNumber.single()
    return (byNumber.ifEmpty { employments }).singleOrNull { employment ->
        val employer = normalised(splitEmployment(employment).first)
        employer.length >= MIN_EMPLOYER_LENGTH && employer in flat
    }
}

private const val MIN_EMPLOYEE_NUMBER_LENGTH = 3
private const val MIN_EMPLOYER_LENGTH = 3
private const val CENTURY = 100
