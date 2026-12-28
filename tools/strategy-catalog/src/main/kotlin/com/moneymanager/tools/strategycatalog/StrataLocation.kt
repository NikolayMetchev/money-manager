package com.moneymanager.tools.strategycatalog

import com.moneymanager.domain.model.CatalogueLocation
import com.opengamma.strata.basics.date.HolidayCalendarIds
import com.opengamma.strata.basics.date.HolidayCalendars
import java.time.DayOfWeek
import java.time.LocalDate as JavaLocalDate

/**
 * A Strata holiday calendar as a location: Strata knows only the [id] and the days, so the name and the zone its
 * days are read in are kept here.
 */
internal data class StrataLocation(
    val id: String,
    val name: String,
    val timeZone: String,
)

/** Every Strata calendar the catalog publishes. */
internal val STRATA_LOCATIONS: List<StrataLocation> =
    listOf(
        StrataLocation("GBLO", "London", "Europe/London"),
        StrataLocation("EUTA", "TARGET (euro area)", "Europe/Berlin"),
        StrataLocation("USNY", "New York", "America/New_York"),
        StrataLocation("JPTO", "Tokyo", "Asia/Tokyo"),
        StrataLocation("CHZU", "Zurich", "Europe/Zurich"),
        StrataLocation("AUSY", "Sydney", "Australia/Sydney"),
        StrataLocation("BRBD", "Brazil", "America/Sao_Paulo"),
        StrataLocation("CATO", "Toronto", "America/Toronto"),
        StrataLocation("CZPR", "Prague", "Europe/Prague"),
        StrataLocation("DKCO", "Copenhagen", "Europe/Copenhagen"),
        StrataLocation("HUBU", "Budapest", "Europe/Budapest"),
        StrataLocation("MXMC", "Mexico City", "America/Mexico_City"),
        StrataLocation("NOOS", "Oslo", "Europe/Oslo"),
        StrataLocation("NZBD", "New Zealand", "Pacific/Auckland"),
        StrataLocation("PLWA", "Warsaw", "Europe/Warsaw"),
        StrataLocation("SEST", "Stockholm", "Europe/Stockholm"),
        StrataLocation("THBA", "Bangkok", "Asia/Bangkok"),
        StrataLocation("ZAJO", "Johannesburg", "Africa/Johannesburg"),
        StrataLocation("FRPA", "Paris", "Europe/Paris"),
        StrataLocation("DEFR", "Frankfurt", "Europe/Berlin"),
        StrataLocation("CAMO", "Montreal", "America/Toronto"),
        StrataLocation("NZAU", "Auckland", "Pacific/Auckland"),
        StrataLocation("NZWE", "Wellington", "Pacific/Auckland"),
        StrataLocation("USGS", "US government securities", "America/New_York"),
        StrataLocation("NYFD", "New York Fed", "America/New_York"),
        StrataLocation("NYSE", "New York Stock Exchange", "America/New_York"),
    )

/** The years Strata's generated calendars cover (`GlobalHolidayCalendars`); outside them it knows only weekends. */
private const val FIRST_YEAR = 1950
private const val LAST_YEAR = 2099

// A weekday Strata closes this often is a weekend day; the rest of its closures are holidays.
private const val WEEKEND_SHARE = 0.9

/** Strata's ids for every calendar with holidays, so a calendar Strata adds can't be left out unnoticed. */
internal fun strataCalendarIds(): Set<String> =
    HolidayCalendars
        .extendedEnum()
        .lookupAll()
        .values
        .map { it.name }
        .filter { it !in WEEKEND_ONLY_IDS }
        .toSet()

private val WEEKEND_ONLY_IDS =
    setOf(HolidayCalendarIds.NO_HOLIDAYS, HolidayCalendarIds.SAT_SUN, HolidayCalendarIds.FRI_SAT, HolidayCalendarIds.THU_FRI)
        .map { it.name }

/** Each of [STRATA_LOCATIONS] as Strata's data gives it. */
internal fun strataCatalogueLocations(): List<CatalogueLocation> = STRATA_LOCATIONS.map(::strataCatalogueLocation)

private fun strataCatalogueLocation(location: StrataLocation): CatalogueLocation {
    val strata = HolidayCalendars.of(location.id)
    val days =
        generateSequence(JavaLocalDate.of(FIRST_YEAR, 1, 1)) { it.plusDays(1) }
            .takeWhile { it.year <= LAST_YEAR }
            .toList()
    val closed = days.filter(strata::isHoliday).toSet()
    val weekend =
        DayOfWeek.entries
            .filter { weekday ->
                val ofWeekday = days.filter { it.dayOfWeek == weekday }
                ofWeekday.count { it in closed } >= ofWeekday.size * WEEKEND_SHARE
            }.toSet()
    return CatalogueLocation(
        name = location.name,
        timeZone = location.timeZone,
        holidays = days.filter { it in closed && it.dayOfWeek !in weekend }.map { it.toString() },
        weekendDays = weekend.sorted().map { it.name },
    )
}
