package com.moneymanager.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.presenter.parts.PageAction
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

private enum class DateBounds(
    val label: String,
) {
    BETWEEN("Between"),
    FROM("From"),
    THROUGH("Through"),
}

@Composable
fun DateRangeButton(
    label: String,
    from: LocalDate?,
    to: LocalDate?,
    openEnded: Boolean = true,
    onChange: (LocalDate?, LocalDate?) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextAction(PageAction(label) { open = true })
    if (open) DateRangeDialog(from, to, { open = false }, onChange, openEnded)
}

// DatePickerDialog is experimental on Web and stable on the JVM.
@Composable
@Suppress("UnnecessaryOptInAnnotation")
@OptIn(ExperimentalMaterial3Api::class)
fun DateRangeDialog(
    from: LocalDate?,
    to: LocalDate?,
    onDismiss: () -> Unit,
    onChange: (LocalDate?, LocalDate?) -> Unit,
    openEnded: Boolean = true,
) {
    var bounds by rememberSaveable {
        mutableStateOf(
            when {
                openEnded && from != null && to == null -> DateBounds.FROM
                openEnded && from == null && to != null -> DateBounds.THROUGH
                else -> DateBounds.BETWEEN
            },
        )
    }
    val start = from?.pickerMillis()
    val end = to?.pickerMillis()
    val years = minOf(1900, from?.year ?: 1900, to?.year ?: 1900)..maxOf(2100, from?.year ?: 2100, to?.year ?: 2100)
    val range =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = start,
            initialSelectedEndDateMillis = end?.takeIf { start != null && start <= it },
            initialDisplayedMonthMillis = start ?: end,
            yearRange = years,
        )
    val single =
        key(bounds) {
            rememberDatePickerState(
                initialSelectedDateMillis =
                    when (bounds) {
                        DateBounds.FROM -> range.selectedStartDateMillis ?: start
                        DateBounds.THROUGH -> range.selectedEndDateMillis ?: end
                        DateBounds.BETWEEN -> null
                    },
                yearRange = years,
            )
        }
    val first =
        when (bounds) {
            DateBounds.BETWEEN -> range.selectedStartDateMillis
            DateBounds.FROM -> single.selectedDateMillis
            DateBounds.THROUGH -> null
        }
    val last =
        when (bounds) {
            DateBounds.BETWEEN -> range.selectedEndDateMillis
            DateBounds.FROM -> null
            DateBounds.THROUGH -> single.selectedDateMillis
        }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val ready = (bounds == DateBounds.THROUGH || first != null) && (bounds == DateBounds.FROM || last != null)
            PrimaryButton(
                PageAction("Apply", enabled = ready) {
                    onChange(first?.pickerDate(), last?.pickerDate())
                    onDismiss()
                },
            )
        },
        dismissButton = {
            TextAction(PageAction("Cancel", run = onDismiss))
            if (openEnded && (from != null || to != null)) {
                TextAction(
                    PageAction("Clear") {
                        onChange(null, null)
                        onDismiss()
                    },
                )
            }
        },
    ) {
        Column {
            if (openEnded) {
                Choices(DateBounds.entries, bounds, { bounds = it }, { it.label }, Modifier.padding(start = 24.dp, top = 8.dp))
            }
            if (bounds == DateBounds.BETWEEN) {
                DateRangePicker(
                    state = range,
                    modifier = Modifier.heightIn(max = 420.dp),
                    headline = { FittedRangeHeadline(range) },
                )
            } else {
                DatePicker(single)
            }
        }
    }
}

@Composable
@Suppress("UnnecessaryOptInAnnotation")
@OptIn(ExperimentalMaterial3Api::class)
private fun FittedRangeHeadline(state: DateRangePickerState) {
    val formatter = remember { DatePickerDefaults.dateFormatter() }
    val start = formatter.formatDate(state.selectedStartDateMillis, state.locale) ?: "Start date"
    val end = formatter.formatDate(state.selectedEndDateMillis, state.locale) ?: "End date"
    val style = LocalTextStyle.current
    BasicText(
        text = "$start - $end",
        modifier =
            Modifier
                .padding(start = 64.dp, end = 12.dp, bottom = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        style = style.copy(color = LocalContentColor.current),
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
    )
}

// Material stores a calendar day as midnight UTC regardless of the user's time zone.
private fun LocalDate.pickerMillis(): Long = atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

private fun Long.pickerDate(): LocalDate = Instant.fromEpochMilliseconds(this).toLocalDateTime(TimeZone.UTC).date
