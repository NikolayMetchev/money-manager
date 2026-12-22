package com.moneymanager.screens.frame

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.pages.frame.Appearance
import com.moneymanager.pages.frame.Place
import com.moneymanager.pages.ledger.LedgerPages
import com.moneymanager.screens.parts.MoneyTheme
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Symbol
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.UprightRule
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.icon

/**
 * The app frame opens the pages available in this slice, at [opensWith], looking as [appearance] says. [onOpen] hears
 * of each place gone to.
 */
@Composable
fun AppFrame(
    ledger: LedgerPages? = null,
    opensWith: Place = Place.FIRST,
    appearance: Appearance = Appearance.SYSTEM,
    onOpen: (Place) -> Unit = {},
) {
    var open by rememberSaveable { mutableStateOf(opensWith) }
    MoneyTheme(appearance) {
        Surface(Modifier.fillMaxSize()) {
            Row {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                    Place.entries.forEach { place ->
                        PlaceRow(place, chosen = place == open) {
                            open = place
                            onOpen(place)
                        }
                    }
                }
                UprightRule()
                if (open == Place.ACCOUNTS && ledger != null) {
                    LedgerView(ledger)
                } else {
                    PageColumn(Modifier.fillMaxWidth()) {
                        PageHeading(open.question)
                        Words("Not built yet", color = Theme.colours.quiet)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(
    place: Place,
    chosen: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .width(with(LocalDensity.current) { PLACES_WIDTH.sp.toDp() })
            .background(if (chosen) Theme.colours.chosen else Color.Transparent)
            .selectable(selected = chosen, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(place.icon, if (chosen) Theme.colours.accent else Theme.colours.quiet, size = 18.dp)
        Words(place.title, style = Theme.type.name)
    }
}

private const val PLACES_WIDTH = 170
