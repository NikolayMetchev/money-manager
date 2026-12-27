package com.moneymanager.database

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber

/** The days on which most places rest. */
val SATURDAY_AND_SUNDAY = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

/** Adds the location, or gives the one of this name these days. */
suspend fun LedgerDatabase.saveHolidayCalendar(
    name: String,
    zone: TimeZone,
    holidays: Set<LocalDate>,
    weekend: Set<DayOfWeek> = SATURDAY_AND_SUNDAY,
): Long =
    this.transactionWithResult {
        require(name.isNotBlank())
        require(weekend.size < DayOfWeek.entries.size) { "A place works on some day of the week" }
        val reads = read.settingsQueries
        val writes = write.settingsQueries
        val existing = reads.calendarByName(name.trim()).awaitAsOneOrNull()
        val dates = holidays.map(LocalDate::toString).sorted()
        val days = weekend.map { it.isoDayNumber.toLong() }.sorted()
        val sameDays =
            existing != null &&
                reads.calendarHolidays(existing.id).awaitAsList() == dates &&
                reads.calendarWeekend(existing.id).awaitAsList() == days
        if (sameDays && existing.time_zone == zone.id) return@transactionWithResult existing.id
        writes.saveHolidayCalendar(name.trim(), zone.id)
        val calendar = reads.calendarByName(name.trim()).awaitAsOne().id
        writes.clearHolidays(calendar)
        for (date in dates) writes.insertHoliday(calendar, date)
        writes.clearWeekend(calendar)
        for (day in days) writes.insertWeekendDay(calendar, day)
        // A new one is used by nothing yet.
        if (existing != null) write.suggestionsQueries.outdateSuggestions()
        write.ledgerQueries.renewMark()
        calendar
    }

/** Removes a location, unless an account is at it or it is the default one. */
suspend fun LedgerDatabase.removeHolidayCalendar(calendar: Long): Unit =
    this.transaction {
        val name = requireNotNull(read.settingsQueries.calendarById(calendar).awaitAsOneOrNull()) { "No location $calendar" }.name
        require(read.settingsQueries.defaultLocation().awaitAsOneOrNull() != calendar) { "$name is the default location" }
        val accounts = read.settingsQueries.accountNamesAt(calendar).awaitAsList()
        require(accounts.isEmpty()) { "$name is used by ${accounts.joinToString()}" }
        write.settingsQueries.deleteCalendar(calendar)
        write.ledgerQueries.renewMark()
    }

suspend fun LedgerDatabase.setLedgerDefaultCurrency(asset: Long): Unit =
    this.transaction {
        if (read.settingsQueries.defaultCurrency().awaitAsOneOrNull() != asset) {
            write.settingsQueries.setDefaultCurrency(asset)
            write.ledgerQueries.renewMark()
        }
    }

suspend fun LedgerDatabase.setLedgerDefaultLocation(calendar: Long): Unit =
    this.transaction {
        if (read.settingsQueries.defaultLocation().awaitAsOneOrNull() != calendar) {
            write.settingsQueries.setDefaultLocation(calendar)
            write.suggestionsQueries.outdateSuggestions()
            write.ledgerQueries.renewMark()
        }
    }

/** The location that counts for an account: the one of [accountLocationsInForce], else the database's. */
suspend fun LedgerDatabase.calendarForAccount(account: Long): Long? {
    val merges =
        read.entitiesQueries
            .activeMerges()
            .awaitAsList()
            .associate { it.entity_id to it.into_entity_id }
    return accountLocationsInForce()[survivorOf(account, merges)] ?: read.settingsQueries.defaultLocation().awaitAsOneOrNull()
}
