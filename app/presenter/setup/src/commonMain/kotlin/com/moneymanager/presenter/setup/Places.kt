package com.moneymanager.presenter.setup

import com.moneymanager.presenter.accounts.counted
import com.moneymanager.query.LocationEntry
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

data class LocationRow(
    val id: Long,
    val name: String,
    val isDefault: Boolean,
    val zone: String,
    val accounts: String,
)

internal fun locationRows(locations: List<LocationEntry>): List<LocationRow> =
    locations.map {
        LocationRow(it.id, it.name, it.isDefault, it.zone, counted(it.accounts.size.toLong(), "account"))
    }

data class LocationPage(
    val id: Long,
    val name: String,
    val zone: String,
    val isDefault: Boolean,
    val weekend: Set<DayOfWeek>,
    val holidays: List<LocalDate>,
    val accounts: List<String>,
) {
    /** Why it can't be removed, or null when it can. */
    val kept: String?
        get() =
            when {
                isDefault -> "It is the default location"
                accounts.isNotEmpty() -> "It is used by ${accounts.joinToString()}"
                else -> null
            }

    /** The holidays by year, the newest year first. */
    val years: List<Pair<Int, List<LocalDate>>>
        get() =
            holidays
                .sorted()
                .groupBy { it.year }
                .toList()
                .sortedByDescending { it.first }
}

internal fun locationPage(location: LocationEntry): LocationPage =
    LocationPage(
        location.id,
        location.name,
        location.zone,
        location.isDefault,
        location.weekend,
        location.holidays,
        location.accounts,
    )

/** A currency or a location that can be the default one. */
data class Option(
    val id: Long,
    val name: String,
    val about: String = "",
)

data class DefaultsPage(
    val currency: Option?,
    val location: Option?,
    val currencies: List<Option>,
    val locations: List<Option>,
)
