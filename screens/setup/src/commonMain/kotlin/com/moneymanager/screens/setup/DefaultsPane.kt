package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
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
            if (asking.busy) WorkingOut()
            OptionPicker("Currency", page.currencies, page.currency?.name.orEmpty()) { chosen ->
                if (chosen != null) asking.ask { pages.places.defaultCurrency(chosen.id) }
            }
            OptionPicker("Location", page.locations, page.location?.name.orEmpty()) { chosen ->
                if (chosen != null) asking.ask { pages.places.defaultLocation(chosen.id) }
            }
            Remark("Used where nothing else says")
        }
    }
}
