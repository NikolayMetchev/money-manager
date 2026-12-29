package com.moneymanager.presenter.checks

import com.moneymanager.presenter.parts.dateText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal fun dayOf(time: Instant): LocalDate = time.toLocalDateTime(TimeZone.UTC).date

internal fun dayText(time: Instant): String = dateText(dayOf(time))
