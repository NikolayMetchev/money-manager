package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.sql.MoneyManagerDatabase
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber

/** The days on which most places rest. */
val SATURDAY_AND_SUNDAY = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

/** Adds the location, or gives the one of this name these days. */
suspend fun MoneyManagerDatabase.saveHolidayCalendar(
    name: String,
    zone: TimeZone,
    holidays: Set<LocalDate>,
    weekend: Set<DayOfWeek> = SATURDAY_AND_SUNDAY,
): Long =
    this.transactionWithResult {
        require(name.isNotBlank())
        require(weekend.size < DayOfWeek.entries.size) { "A place works on some day of the week" }
        val queries = settingsQueries
        val existing = queries.calendarByName(name.trim()).awaitAsOneOrNull()
        val dates = holidays.map(LocalDate::toString).sorted()
        val days = weekend.map { it.isoDayNumber.toLong() }.sorted()
        val sameDays =
            existing != null &&
                queries.calendarHolidays(existing.id).awaitAsList() == dates &&
                queries.calendarWeekend(existing.id).awaitAsList() == days
        if (sameDays && existing.time_zone == zone.id) return@transactionWithResult existing.id
        queries.saveHolidayCalendar(name.trim(), zone.id)
        val calendar = queries.calendarByName(name.trim()).awaitAsOne().id
        queries.clearHolidays(calendar)
        for (date in dates) queries.insertHoliday(calendar, date)
        queries.clearWeekend(calendar)
        for (day in days) queries.insertWeekendDay(calendar, day)
        // A new one is used by nothing yet.
        if (existing != null) suggestionsQueries.outdateSuggestions()
        ledgerQueries.renewMark()
        calendar
    }

/** Removes a location, unless an account is at it or it is the default one. */
suspend fun MoneyManagerDatabase.removeHolidayCalendar(calendar: Long): Unit =
    this.transaction {
        val name = requireNotNull(settingsQueries.calendarById(calendar).awaitAsOneOrNull()) { "No location $calendar" }.name
        require(settingsQueries.defaultLocation().awaitAsOneOrNull() != calendar) { "$name is the default location" }
        val accounts = settingsQueries.accountNamesAt(calendar).awaitAsList()
        require(accounts.isEmpty()) { "$name is used by ${accounts.joinToString()}" }
        settingsQueries.deleteCalendar(calendar)
        ledgerQueries.renewMark()
    }

suspend fun MoneyManagerDatabase.setLedgerDefaultCurrency(asset: Long): Unit =
    this.transaction {
        if (settingsQueries.defaultCurrency().awaitAsOneOrNull() != asset) {
            settingsQueries.setDefaultCurrency(asset)
            ledgerQueries.renewMark()
        }
    }

suspend fun MoneyManagerDatabase.setLedgerDefaultLocation(calendar: Long): Unit =
    this.transaction {
        if (settingsQueries.defaultLocation().awaitAsOneOrNull() != calendar) {
            settingsQueries.setDefaultLocation(calendar)
            suggestionsQueries.outdateSuggestions()
            ledgerQueries.renewMark()
        }
    }

/** The location that counts for an account: the one of [accountLocationsInForce], else the database's. */
suspend fun MoneyManagerDatabase.calendarForAccount(account: Long): Long? {
    val merges = entitiesQueries.activeMerges().awaitAsList().associate { it.entity_id to it.into_entity_id }
    return accountLocationsInForce()[survivorOf(account, merges)] ?: settingsQueries.defaultLocation().awaitAsOneOrNull()
}
