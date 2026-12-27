@file:Suppress("MagicNumber") // Made-up amounts and days are the data itself.

package com.moneymanager.sampledata

import app.cash.sqldelight.async.coroutines.awaitAsList
import com.moneymanager.database.completeSetup
import com.moneymanager.database.saveHolidayCalendar
import com.moneymanager.database.setLedgerDefaultCurrency
import com.moneymanager.database.setLedgerDefaultLocation
import com.moneymanager.importengineapi.Setting
import com.moneymanager.importer.changeSetting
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

/** An account's own place. What is added after it is matched with that. */
internal suspend fun SampleContext.addAccountLocation() {
    val paris =
        database.read.settingsQueries
            .holidayCalendars()
            .awaitAsList()
            .first { it.name == "Paris" }
            .id
    database.changeSetting(account("Cafe de Flore"), Setting.Location(paris), now)
}

/** The default currency, which needs the asset to be there, and the wizard done. */
internal suspend fun SampleContext.finish() {
    database.setLedgerDefaultCurrency(asset("GBP"))
    database.completeSetup()
}
