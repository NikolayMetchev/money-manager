package com.moneymanager.core.db

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.core.db.sql.MoneyManagerDatabase
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

suspend fun MoneyManagerDatabase.saveHolidayCalendar(
    name: String,
    zone: TimeZone,
    holidays: Set<LocalDate>,
): Long =
    this.transactionWithResult {
        require(name.isNotBlank())
        val queries = settingsQueries
        val existing = queries.calendarByName(name.trim()).awaitAsOneOrNull()
        val dates = holidays.map(LocalDate::toString).sorted()
        if (existing != null && existing.time_zone == zone.id && queries.calendarHolidays(existing.id).awaitAsList() == dates) {
            return@transactionWithResult existing.id
        }
        queries.saveHolidayCalendar(name.trim(), zone.id)
        val calendar = queries.calendarByName(name.trim()).awaitAsOne().id
        queries.clearHolidays(calendar)
        for (date in dates) queries.insertHoliday(calendar, date)
        // A new one is used by nothing yet.
        if (existing != null) suggestionsQueries.outdateSuggestions()
        ledgerQueries.renewMark()
        calendar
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

suspend fun MoneyManagerDatabase.setAccountHolidayCalendar(
    account: Long,
    calendar: Long?,
): Unit =
    this.transaction {
        if (settingsQueries.accountLocation(account).awaitAsOneOrNull() != calendar) {
            if (calendar != null) settingsQueries.setAccountLocation(account, calendar) else settingsQueries.clearAccountLocation(account)
            suggestionsQueries.outdateSuggestions()
            ledgerQueries.renewMark()
        }
    }

suspend fun MoneyManagerDatabase.calendarForAccount(account: Long): Long? =
    this.settingsQueries.accountLocation(account).awaitAsOneOrNull() ?: settingsQueries.defaultLocation().awaitAsOneOrNull()
