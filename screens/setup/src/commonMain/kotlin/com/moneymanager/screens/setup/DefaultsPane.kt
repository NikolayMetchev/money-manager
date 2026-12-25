package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.pages.setup.DefaultsPage
import com.moneymanager.pages.setup.PlacePages
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.WorkingOut
import com.moneymanager.screens.parts.rememberAsking

@Composable
internal fun PaneScope.DefaultsPane(pages: SetupPages) {
    val result by read(pages) { pages.places.defaults() }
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
