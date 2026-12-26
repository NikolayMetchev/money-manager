package com.moneymanager.core.strategy

import com.moneymanager.bigdecimal.BigDecimal
import kotlinx.datetime.LocalDate

/** What a typed page says: a payslip, or a document that states a whole year, such as a P60. */
enum class TypedPayKind(
    internal val word: String,
) {
    PAYSLIP("payslip"),
    P60("p60"),
}

/** An amount as it is booked: what leaves an account is negative. A net pay names no account. */
data class TypedPayLine(
    val amount: BigDecimal,
    val currency: String,
    val account: String = "",
    val figure: String = "",
    val description: String = "",
    /** A second figure that it counts towards, as what is given up does beside the gross pay. */
    val also: String = "",
)

/** A total as it is printed, signed like the lines that it counts, over the days [from] to [to]. */
data class TypedPayTotal(
    val amount: BigDecimal,
    val currency: String,
    val account: String,
    val figure: String,
    val from: LocalDate,
    val to: LocalDate,
)

/**
 * A payslip or a P60 as a person types it on the page of a PDF that was misread. [page] writes it as lines of text, which
 * the "Typed pay" strategy reads back, so it is kept with the file like any other page and needs no layout of a payroll.
 */
data class TypedPay(
    val kind: TypedPayKind,
    val employer: String,
    val employee: String,
    /** The pay day, or the last day of the year of a P60. */
    val date: LocalDate,
    val lines: List<TypedPayLine> = emptyList(),
    val totals: List<TypedPayTotal> = emptyList(),
    /** The month or the week that the payslip states, of which there is at most one. */
    val month: Int? = null,
    val week: Int? = null,
    /** MM-dd: when the year begins. */
    val yearStart: String = "04-06",
    /** More details for people, by the name of the attribute: see [TYPED_PAY_DETAILS]. */
    val details: Map<String, String> = emptyMap(),
) {
    fun page(): List<String> {
        require(month == null || week == null) { "A payslip is for a month or a week" }
        require(details.keys.all { it in TYPED_PAY_DETAILS }) { "Not a detail of a pay document: ${details.keys - TYPED_PAY_DETAILS}" }
        val header =
            listOfNotNull(
                TYPED_PAY_MARK,
                field("document", kind.word),
                field("employer", employer),
                field("employee", employee),
                field("date", date.toString()),
                field("year start", yearStart),
                month?.let { field("month", it.toString()) },
                week?.let { field("week", it.toString()) },
            ) + details.map { [name, value] -> field(name, value) }
        return header +
            lines.map {
                val figures = listOf(it.figure, it.also).filter(String::isNotBlank).joinToString(" + ")
                field("line", it.account, it.currency, it.amount.toString(), figures, it.description)
            } +
            totals.map { field("total", it.account, it.currency, it.amount.toString(), it.figure, it.from.toString(), it.to.toString()) }
    }

    private fun field(vararg parts: String): String {
        require(parts.none { '|' in it || '\n' in it }) { "A typed field can't hold a | or a new line" }
        return parts.joinToString(SEPARATOR) { it.trim() }
    }
}

private const val SEPARATOR = " | "
internal const val TYPED_PAY_MARK = "Typed pay"

/** The details of a pay document that a typed page can hold, under the names that the payslip strategies give them. */
val TYPED_PAY_DETAILS: Set<String> =
    setOf(
        "Tax code",
        "NI category",
        "NI earnings at the lower limit",
        "NI earnings to the primary threshold",
        "NI earnings to the upper limit",
    )
