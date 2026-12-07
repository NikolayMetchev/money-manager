package com.moneymanager.importer

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.calendar.AccountCalendars
import com.moneymanager.domain.model.calendar.BusinessDayCalendar
import com.moneymanager.domain.model.calendar.CombinedCalendar
import com.moneymanager.domain.model.calendar.HolidayCalendar
import com.moneymanager.domain.model.calendar.WeekendOnlyCalendar

/**
 * Which days count for a business-day reconcile window between two records: the calendars of the locations of the
 * accounts either record touches (an account's own `location` attribute), combined so a day is a business day only
 * where every one of them is open. Accounts without a location (a merchant, a description-derived placeholder) don't
 * pull in the default; only when none of the accounts has one does the database's [defaultLocation] apply, and
 * without that the week's Saturday and Sunday are the only days off.
 */
class SettlementCalendars(
    private val locations: Map<AccountId, String>,
    private val defaultLocation: String?,
    calendars: List<HolidayCalendar>,
) : AccountCalendars {
    private val byCode = calendars.associateBy { it.id }

    /** Everything these calendars decide by, as text: a match sync whose fingerprint differs matches the whole database (#1712). */
    val fingerprint: String by lazy {
        buildString {
            locations.entries.sortedBy { it.key.id }.forEach { [account, code] -> append(account.id).append('=').append(code).append(';') }
            append('|').append(defaultLocation).append('|')
            calendars.sortedBy { it.id }.forEach { append(it).append(';') }
        }
    }
    private val combined = mutableMapOf<List<String>, BusinessDayCalendar>()

    override fun forAccounts(accounts: Iterable<AccountId>): BusinessDayCalendar {
        val codes =
            accounts
                .mapNotNull { locations[it] }
                .distinct()
                .sorted()
                .ifEmpty { listOfNotNull(defaultLocation) }
        return calendarOf(codes)
    }

    /**
     * Every location in use at once: no pair's calendar has fewer business days, so walking a window on this one
     * reaches at least as far as any pair's would. What candidate loading widens by, and what bounds the records the
     * matcher compares. Without a default location a pair of accounts without one is on Saturday-and-Sunday weekends,
     * which a location may not close on (a Friday-and-Saturday weekend), so those are closed here too. Null when a location
     * in use has no installed calendar: nothing bounds a pair then, and only a pair naming that location fails, on its own
     * calendar.
     */
    override val strictest: BusinessDayCalendar? by lazy {
        val codes = (locations.values + listOfNotNull(defaultLocation)).distinct().sorted()
        if (codes.any { it !in byCode }) return@lazy null
        if (defaultLocation == null &&
            codes.isNotEmpty()
        ) {
            CombinedCalendar(codes.map(::calendar) + WeekendOnlyCalendar)
        } else {
            calendarOf(codes)
        }
    }

    private fun calendarOf(codes: List<String>): BusinessDayCalendar =
        when (codes.size) {
            0 -> WeekendOnlyCalendar
            1 -> calendar(codes.single())
            else -> combined.getOrPut(codes) { CombinedCalendar(codes.map(::calendar)) }
        }

    private fun calendar(code: String): HolidayCalendar =
        byCode[code] ?: error("Location '$code' has no holiday calendar: add one, or choose another location for its accounts")

    companion object {
        /** No locations: every pair is on a Saturday-and-Sunday weekend. */
        val WEEKENDS_ONLY = SettlementCalendars(emptyMap(), null, emptyList())
    }
}
