package com.moneymanager.query

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

data class LocationEntry(
    val id: Long,
    val name: String,
    val zone: String,
    val weekend: Set<DayOfWeek>,
    val holidays: List<LocalDate>,
    /** The accounts that are at it, by their own setting. */
    val accounts: List<String>,
    val isDefault: Boolean,
)
