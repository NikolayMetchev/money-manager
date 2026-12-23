package com.moneymanager.core.sampledata

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.number

/** Every date of the sample, counted back from today, so that the newest data is always recent. */
internal class SampleDates(
    val today: LocalDate,
) {
    /** The last tax year that has ended: it starts on 6 April of this year. */
    val taxYear: Int = if (today >= LocalDate(today.year, APRIL, TAX_YEAR_END_DAY + 1)) today.year - 1 else today.year - 2

    fun daysAgo(days: Int): LocalDate = today.minus(days, DateTimeUnit.DAY)

    /** Pay day of the month [month] (from 0, April) of the tax year. */
    fun payDay(month: Int): LocalDate {
        val number = (APRIL - 1 + month) % MONTHS + 1
        return LocalDate(if (number >= APRIL) taxYear else taxYear + 1, number, PAY_DAY)
    }

    private companion object {
        const val APRIL = 4
        const val TAX_YEAR_END_DAY = 5
        const val PAY_DAY = 28
        const val MONTHS = 12
    }
}

internal fun LocalDate.slashed(): String = "${day.pad()}/${month.number.pad()}/$year"

internal fun LocalDate.compact(): String = "$year${month.number.pad()}${day.pad()}"

internal fun Int.pad(): String = toString().padStart(2, '0')
