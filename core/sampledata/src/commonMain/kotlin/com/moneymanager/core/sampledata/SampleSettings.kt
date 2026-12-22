@file:Suppress("MagicNumber") // Made-up amounts and days are the data itself.

package com.moneymanager.core.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.core.db.completeSetup
import com.moneymanager.core.db.saveHolidayCalendar
import com.moneymanager.core.db.setAccountHolidayCalendar
import com.moneymanager.core.db.setLedgerDefaultCurrency
import com.moneymanager.core.db.setLedgerDefaultLocation
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext

/** Places with their holidays, the database's own first, so that business days are counted by them from the start. */
internal suspend fun SampleContext.addSettings() {
    val holidays = { days: List<Pair<Int, Int>> ->
        (dates.taxYear - 1..dates.taxYear + 2).flatMapTo(mutableSetOf()) { year -> days.map { LocalDate(year, it.first, it.second) } }
    }
    val london =
        database.saveHolidayCalendar("London", TimeZoneContext.System.get("Europe/London"), holidays(listOf(1 to 1, 12 to 25, 12 to 26)))
    database.saveHolidayCalendar("Paris", TimeZoneContext.System.get("Europe/Paris"), holidays(listOf(1 to 1, 7 to 14, 12 to 25)))
    database.setLedgerDefaultLocation(london)
}

/** What needs the accounts and assets to be there: an account's own place, the default currency and the wizard done. */
internal suspend fun SampleContext.finish() {
    val paris =
        database.settingsQueries
            .holidayCalendars()
            .awaitAsList()
            .first { it.name == "Paris" }
            .id
    database.setAccountHolidayCalendar(account("Cafe de Flore"), paris)
    database.setLedgerDefaultCurrency(asset("GBP"))
    database.completeSetup()
}
