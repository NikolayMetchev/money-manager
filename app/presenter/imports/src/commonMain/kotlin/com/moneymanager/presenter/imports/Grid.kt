package com.moneymanager.presenter.imports

/** A sheet of a workbook, to look at one at a time. */
data class SheetTab(
    val sheet: Long,
    val name: String,
)

/** A column of a file, as its rows are shown under it. */
data class GridColumn(
    val number: Long,
    val name: String,
    /** About how many letters wide what is in it is. */
    val width: Int,
    /** It stays while a wide file is scrolled sideways: the date and the amount. */
    val pinned: Boolean = false,
    /** It holds figures, which stand at the right. */
    val atEnd: Boolean = false,
)

/** The rows of one sheet of a file under its columns. */
data class FileRows(
    val sheets: List<SheetTab>,
    val sheet: Long,
    val columns: List<GridColumn>,
    val rows: List<RowLine>,
    /** Whether there are more rows like these. */
    val more: Boolean,
)

private const val NARROWEST = 4
private const val WIDEST = 36

private val DATE = Regex("""^(\d{4}-\d{2}-\d{2}|\d{8}|\d{1,2}[-/. ](\d{1,2}|[A-Za-z]{3,})[-/. ]\d{2,4})([ T].*)?$""")
private val FIGURE = Regex("""^[-+]?[£$€]?[-+]?\d{1,3}(,?\d{3})*(\.\d+)?$""")
private val DATE_NAMES = listOf("date", "time")
private val AMOUNT_NAMES = listOf("amount", "value", "money", "debit", "credit", "paid", "change")

/**
 * The columns that [rows] are shown under: those that [names] names, and any other that a row has a cell in. The date and
 * the amount are told by their names, else by what they hold.
 */
fun gridColumns(
    names: Map<Long, String>,
    rows: List<RowLine>,
): List<GridColumn> {
    val numbers = (names.keys + rows.flatMap { it.cells.keys }).sorted()
    val values = numbers.associateWith { number -> rows.mapNotNull { it.cells[number] } }
    val figures = numbers.filter { number -> values.getValue(number).let { it.isNotEmpty() && it.all(FIGURE::matches) } }.toSet()
    // A column of eight digits may be either, so one that reads as a date isn't taken for figures.
    val dates = numbers.filter { number -> values.getValue(number).let { it.isNotEmpty() && it.all(DATE::matches) } }.toSet()

    fun named(words: List<String>) =
        numbers.firstOrNull { number ->
            val name = names[number].orEmpty().lowercase()
            words.any { it in name }
        }
    val date = named(DATE_NAMES) ?: dates.firstOrNull()
    val amount =
        numbers.firstOrNull { number ->
            number != date && number in figures && AMOUNT_NAMES.any { it in names[number].orEmpty().lowercase() }
        } ?: named(AMOUNT_NAMES)?.takeIf { it != date } ?: figures.firstOrNull { it != date && it !in dates }
    return numbers.map { number ->
        val name = names[number].orEmpty().ifEmpty { "Column ${number + 1}" }
        val longest = maxOf(name.length, values.getValue(number).maxOfOrNull { it.length } ?: 0)
        GridColumn(
            number,
            name,
            longest.coerceIn(NARROWEST, WIDEST),
            pinned = number == date || number == amount,
            atEnd = number in figures && number !in dates,
        )
    }
}

/** [values] with the value [value] of [column] ticked or not. A column with nothing ticked isn't narrowed. */
fun ticked(
    values: Map<Long, Set<String>>,
    column: Long,
    value: String,
): Map<Long, Set<String>> {
    val now = values[column].orEmpty()
    val next = if (value in now) now - value else now + value
    return if (next.isEmpty()) values - column else values + (column to next)
}
