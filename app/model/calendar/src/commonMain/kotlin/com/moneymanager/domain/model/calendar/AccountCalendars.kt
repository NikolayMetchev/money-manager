package com.moneymanager.domain.model.calendar

import com.moneymanager.domain.model.AccountId

/**
 * The calendars a business-day window between two records is counted on: the pair's own, from the accounts the records
 * touch ([forAccounts]), and the [strictest], which no pair's calendar has fewer business days than. A window walked on
 * the strictest reaches at least as far as any pair's would, which bounds the records worth comparing at all. Null when no
 * one calendar can stand for every pair (a location whose calendar isn't installed): then nothing bounds them.
 */
interface AccountCalendars {
    fun forAccounts(accounts: Iterable<AccountId>): BusinessDayCalendar

    val strictest: BusinessDayCalendar?

    companion object {
        /** No locations: every pair is on a Saturday-and-Sunday weekend. */
        val WEEKENDS_ONLY: AccountCalendars =
            object : AccountCalendars {
                override fun forAccounts(accounts: Iterable<AccountId>): BusinessDayCalendar = WeekendOnlyCalendar

                override val strictest: BusinessDayCalendar = WeekendOnlyCalendar
            }
    }
}
