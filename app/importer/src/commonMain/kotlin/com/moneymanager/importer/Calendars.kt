package com.moneymanager.importer

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import com.moneymanager.database.LedgerDatabase
import com.moneymanager.database.accountLocationsInForce
import com.moneymanager.database.survivorOf
import com.moneymanager.observationmatcher.weekendOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

internal data class MatchingCalendar(
    val zone: TimeZone,
    val holidays: Set<LocalDate>,
    val weekend: Int,
)

/** Where each account is, to count the days between two records as matching does. */
internal class MatchingCalendars(
    private val database: LedgerDatabase,
    private val locations: Map<Long, Long>,
    private val merges: Map<Long, Long>,
    private val default: Long?,
    /** What was read before: a calendar that is still the same is that very one, so records share its holidays. */
    private val before: Map<Long, MatchingCalendar>,
) {
    private val calendars = mutableMapOf<Long, MatchingCalendar>()

    /** The calendar of the place of [account], else of the default location. Null if there is neither. */
    suspend fun of(account: Long?): MatchingCalendar? {
        val calendar = account?.let { locations[survivorOf(it, merges)] } ?: default ?: return null
        return at(calendar)
    }

    suspend fun everywhere(): CalendarPlaces =
        CalendarPlaces(locations, merges, default, (locations.values + listOfNotNull(default)).toSet().associateWith { at(it) })

    private suspend fun at(calendar: Long): MatchingCalendar =
        calendars.getOrPut(calendar) {
            val settings = database.read.settingsQueries
            val read =
                MatchingCalendar(
                    TimeZoneContext.System.get(settings.calendarById(calendar).awaitAsOne().time_zone),
                    settings
                        .calendarHolidays(calendar)
                        .awaitAsList()
                        .map(LocalDate::parse)
                        .toSet(),
                    weekendOf(settings.calendarWeekend(calendar).awaitAsList().map { it.toInt() }),
                )
            before[calendar]?.takeIf { it == read } ?: read
        }
}

internal suspend fun LedgerDatabase.matchingCalendars(before: Map<Long, MatchingCalendar> = emptyMap()): MatchingCalendars =
    MatchingCalendars(
        this,
        accountLocationsInForce(),
        activeMerges(),
        read.settingsQueries.defaultLocation().awaitAsOneOrNull(),
        before,
    )

/** Everything that says where accounts are and which days are closed there. */
internal data class CalendarPlaces(
    val locations: Map<Long, Long>,
    val merges: Map<Long, Long>,
    val default: Long?,
    val calendars: Map<Long, MatchingCalendar>,
)
