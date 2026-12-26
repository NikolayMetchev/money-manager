package com.moneymanager.screens.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.dateText
import com.moneymanager.pages.parts.typedDate
import com.moneymanager.pages.setup.LocationPage
import com.moneymanager.pages.setup.LocationRef
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.AppDialog
import com.moneymanager.screens.parts.DateInput
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.Form
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TickBox
import com.moneymanager.screens.parts.WorkingOut
import com.moneymanager.screens.parts.rememberAsking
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
    val result by read(pages, ref) { pages.places.page(ref.location) }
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
