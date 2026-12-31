package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek

private val SATURDAY_AND_SUNDAY = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

@Composable
internal fun PaneScope.LocationsPane(pages: SetupPages) {
    val result by readCached("settings.places.list", pages) { pages.places.list() }
    var adding by remember { mutableStateOf(false) }
    val asking = rememberAsking("locations")
    val scope = rememberCoroutineScope()
    ReadContent(result) { locations ->
        PageColumn {
            val add = PageAction("Add one", writes = true) { adding = true }
            val catalogue = PageAction("From catalogue") { open(SetupRef(SetupPage.CATALOGUE)) }
            PageHeading("Locations", actions = listOfNotNull(add, catalogue.takeIf { pages.catalogue != null }), back = back)
            if (locations.isEmpty()) Empty("There are no locations yet. Weekends are the only days off")
            locations.forEach { location ->
                ListRow(
                    location.name,
                    about = listOfNotNull("the default".takeIf { location.isDefault }, location.zone).joinToString("  ·  "),
                    note = location.accounts,
                    chosen = chosen == LocationRef(location.id),
                    onClick = { open(LocationRef(location.id)) },
                )
            }
        }
    }
    if (adding) {
        AddLocationDialog({ adding = false }) { name, zone ->
            asking.ask(onSaved = { scope.launch { pages.places.named(name)?.let { open(LocationRef(it)) } } }) {
                pages.places.save(name, zone, emptySet(), SATURDAY_AND_SUNDAY)
            }
        }
    }
}

@Composable
private fun AddLocationDialog(
    onClose: () -> Unit,
    onAdd: (name: String, zone: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var zone by remember { mutableStateOf("") }
    AppDialog("Add a location", onDismiss = onClose) {
        Form(
            PageAction("Add", name.isNotBlank() && zone.isNotBlank(), writes = true) {
                onClose()
                onAdd(name, zone)
            },
            onClose,
        ) {
            TextInput(name, { name = it }, "Name, such as Madrid")
            TextInput(zone, { zone = it }, "Time zone, such as Europe/Madrid")
        }
    }
}
