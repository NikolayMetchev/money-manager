package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.dateText
import com.moneymanager.presenter.parts.typedDate
import com.moneymanager.presenter.setup.LocationPage
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.DateInput
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.todayIn
import kotlin.time.Clock

private enum class LocationDialog { ZONE, HOLIDAY }

@Composable
internal fun PaneScope.LocationPane(
    pages: SetupPages,
    ref: LocationRef,
) {
    val result by readCached("settings.places.page", pages, ref) { pages.places.page(ref.location) }
    val asking = rememberAsking(ref)
    var dialog by remember(ref) { mutableStateOf<LocationDialog?>(null) }
    ReadContent(result) { page ->
        if (page == null) {
            Empty("There is no such location any more")
            return@ReadContent
        }

        fun save(
            zone: String = page.zone,
            holidays: Set<LocalDate> = page.holidays.toSet(),
            weekend: Set<DayOfWeek> = page.weekend,
        ) = asking.ask { pages.places.save(page.name, zone, holidays, weekend) }
        PageColumn {
            PageHeading(page.name, facts = listOfNotNull("The default".takeIf { page.isDefault }), back = back)
            if (asking.busy) WorkingOut()
            LinkRow("Time zone", onClick = { dialog = LocationDialog.ZONE }, says = page.zone, writes = true)
            Section("Weekend") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    DayOfWeek.entries.forEach { day ->
                        TickBox(day.label, day in page.weekend, { ticked ->
                            save(weekend = if (ticked) page.weekend + day else page.weekend - day)
                        }, writes = true)
                    }
                }
            }
            Holidays(page, { dialog = LocationDialog.HOLIDAY }) { day -> save(holidays = page.holidays.toSet() - day) }
            Section("Accounts here") {
                if (page.accounts.isEmpty()) Remark("No account is set to this location")
                page.accounts.forEach { ListRow(it) }
            }
            if (!page.isDefault) {
                TextAction(PageAction("Make it the default", writes = true) { asking.ask { pages.places.defaultLocation(page.id) } })
            }
            TextAction(
                PageAction("Remove", enabled = page.kept == null, writes = true) {
                    asking.ask(onSaved = ::close) { pages.places.remove(page.id) }
                },
            )
            page.kept?.let { Remark(it) }
        }
        when (dialog) {
            LocationDialog.ZONE -> {
                TextDialog("Time zone", "Such as Europe/London", "Save", { dialog = null }, page.zone) { save(zone = it) }
            }

            LocationDialog.HOLIDAY -> {
                HolidayDialog({ dialog = null }) { day -> save(holidays = page.holidays.toSet() + day) }
            }

            null -> {}
        }
    }
}

private val DayOfWeek.label: String get() = name.lowercase().replaceFirstChar { it.uppercase() }

@Composable
private fun Holidays(
    page: LocationPage,
    onAdd: () -> Unit,
    onRemove: (LocalDate) -> Unit,
) {
    Section("Holidays") {
        if (page.years.isEmpty()) Remark("No holidays")
        page.years.forEach { [year, days] ->
            var open by rememberSaveable(page.id, year) { mutableStateOf(false) }
            Folded(year.toString(), open, { open = it }, says = if (days.size == 1) "1 day" else "${days.size} days") {
                days.forEach { day ->
                    ListRow(dateText(day))
                    TextAction(PageAction("Remove ${dateText(day)}", writes = true) { onRemove(day) })
                }
            }
        }
        TextAction(PageAction("Add a holiday", run = onAdd, writes = true))
    }
}

@Composable
private fun HolidayDialog(
    onClose: () -> Unit,
    onAdd: (LocalDate) -> Unit,
) {
    val today = remember { Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()) }
    var date by remember { mutableStateOf("") }
    val day = typedDate(date, today)
    AppDialog("Add a holiday", onDismiss = onClose) {
        Form(
            PageAction("Add", day != null, writes = true) {
                onClose()
                day?.let(onAdd)
            },
            onClose,
        ) {
            DateInput(date, { date = it }, today, label = "Day")
        }
    }
}
