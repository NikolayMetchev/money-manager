package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.presenter.setup.DefaultsPage
import com.moneymanager.presenter.setup.PlacePages
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.WorkingOut
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

@Composable
internal fun PaneScope.DefaultsPane(pages: SetupPages) {
    val result by readCached("settings.places.defaults", pages) { pages.places.defaults() }
    val asking = rememberAsking("defaults")
    ReadContent(result) { page ->
        PageColumn {
            PageHeading("Defaults", back = back)
            DefaultsFields(pages.places, page, asking)
        }
    }
}

/** The currency and the location that are used where nothing else says, as Set-up and the wizard show them. */
@Composable
fun DefaultsFields(
    places: PlacePages,
    page: DefaultsPage,
    asking: Asking,
    onSaved: () -> Unit = {},
) {
    if (asking.busy) WorkingOut()
    OptionPicker("Currency", page.currencies, page.currency?.name.orEmpty(), writes = true) { chosen ->
        if (chosen != null) asking.ask(onSaved) { places.defaultCurrency(chosen.id) }
    }
    OptionPicker("Location", page.locations, page.location?.name.orEmpty(), writes = true) { chosen ->
        if (chosen != null) asking.ask(onSaved) { places.defaultLocation(chosen.id) }
    }
    Remark("Used where nothing else says")
}
