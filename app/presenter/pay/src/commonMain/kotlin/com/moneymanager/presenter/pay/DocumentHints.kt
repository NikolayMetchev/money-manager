package com.moneymanager.presenter.pay

import kotlinx.datetime.LocalDate

/** Which document a PDF's text looks like. */
enum class DocumentKind { PAYSLIP, P60 }

/**
 * What can be made out of a PDF's text, however badly it was read: the form starts from this. Anything the text doesn't
 * say is null, and a person says it.
 */
data class DocumentHints(
    val kind: DocumentKind?,
    val payDay: LocalDate?,
    /** The year that a tax year starts in, such as 2024 for 2024/25, from a P60. */
    val taxYear: Int?,
    /** The subject of a job that is here and that the text points to. */
    val job: String?,
)

private val P60_TITLE = Regex("""P60\s+End\s+of\s+Year""", RegexOption.IGNORE_CASE)

// Words only a payslip prints.
private val PAYSLIP_WORDS =
    Regex("""Pay\s*Day|Payment\s+Advice|Pay\s*slip|Tax\s+Period|\bNet\s+Pay\b""", RegexOption.IGNORE_CASE)
private val PAY_DAY_LABEL = Regex("""Pay\s*Day|Payment\s+Advice|Pay(?:ment)?\s+Date""", RegexOption.IGNORE_CASE)

// A bare `Date`, which some payslips print their pay day beside, but others a period's start or end.
private val DATE_LABEL = Regex("""\bDate\b""", RegexOption.IGNORE_CASE)

// A date as a payslip prints it (dd/MM/yyyy), or as a scan may leave it: other separators, stray spaces inside.
private val DATE =
    Regex("""(?<![\d/.\-])(\d\s?\d)\s*[/.\-]\s*(\d\s?\d)\s*[/.\-]\s*(20\d\d|19\d\d)(?!\d)""")

// A date with a two-digit year, parted by slashes only, as a sort code is parted by dashes: `24/10/14`.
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

private const val SHORTEST_EMPLOYEE_NUMBER = 3
private const val SHORTEST_EMPLOYER = 3
private const val CENTURY = 100

/** The kind of document that the words of [lines] are of, if they say. */
internal fun documentKind(lines: List<String>): DocumentKind? {
    val whole = lines.joinToString("\n")
    return when {
        P60_TITLE.containsMatchIn(whole) -> DocumentKind.P60
        PAYSLIP_WORDS.containsMatchIn(whole) -> DocumentKind.PAYSLIP
        else -> null
    }
}

/** Reads [lines] for the kind of document, the pay day or tax year, and which of [jobs] it is of. */
fun documentHints(
    lines: List<String>,
    jobs: Collection<String>,
): DocumentHints {
    val whole = lines.joinToString("\n")
    val kind = documentKind(lines)
    return DocumentHints(
        kind = kind,
        payDay = if (kind == DocumentKind.P60) null else payDayIn(lines),
        taxYear = if (kind == DocumentKind.PAYSLIP) null else taxYearIn(whole),
        job = jobIn(whole, jobs),
    )
}

// The date on a pay day's line first, not the period's start or an address's, then on a line labelled just `Date`, then any.
private fun payDayIn(lines: List<String>): LocalDate? =
    listOf(PAY_DAY_LABEL, DATE_LABEL).firstNotNullOfOrNull { label ->
        lines.filter { label.containsMatchIn(it) }.firstNotNullOfOrNull { datesIn(it).firstOrNull() }
    } ?: lines.firstNotNullOfOrNull { datesIn(it).firstOrNull() }

/** Every date in [text], in the order that it prints them. */
private fun datesIn(text: String): List<LocalDate> {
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

// The job whose employee number, else whose employer's name, the text carries, if it names only one.
private fun jobIn(
    text: String,
    jobs: Collection<String>,
): String? {
    val byNumber =
        jobs.filter { job ->
            val number = job.substringAfterLast(" #", "")
            number.length >= SHORTEST_EMPLOYEE_NUMBER && Regex("""(?<!\d)0*${Regex.escape(number)}(?!\d)""").containsMatchIn(text)
        }
    if (byNumber.size == 1) return byNumber.single()
    val flat = normalised(text)
    return (byNumber.ifEmpty { jobs }).singleOrNull { job ->
        val employer = normalised(job.substringBeforeLast(" #"))
        employer.length >= SHORTEST_EMPLOYER && employer in flat
    }
}
