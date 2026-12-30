package com.moneymanager.ui.foundation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.presenter.core.Place
import com.moneymanager.ui.components.Icon
import com.moneymanager.ui.components.Symbol
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.icon
import com.moneymanager.ui.components.touchable

private const val PLACES_WIDTH = 170
private const val DIMMED_PLACE_ALPHA = 0.38f

/** The places down the side of a window, or those behind "More" on a small screen. */
@Composable
internal fun PlacesList(
    places: List<Place>,
    chosen: Place,
    searching: Boolean,
    counts: PageRead<Map<Place, Int>>,
    onChoose: (Place) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
    only: Place? = null,
) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        PlaceRow(name = "Search", icon = Icon.SEARCH, chosen = searching, role = Role.Button, enabled = only == null, onClick = onSearch)
        places.forEach { place ->
            PlaceRow(
                place.title,
                place.icon,
                !searching && place == chosen,
                Role.Tab,
                (counts as? PageRead.Ready)?.value?.get(place),
                counting = place == Place.TO_DO && counts is PageRead.Waiting,
                enabled = only == null || only == place,
            ) { onChoose(place) }
        }
    }
}

@Composable
private fun PlaceRow(
    name: String,
    icon: Icon,
    chosen: Boolean,
    role: Role,
    count: Int? = null,
    counting: Boolean = false,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .width(with(LocalDensity.current) { PLACES_WIDTH.sp.toDp() })
            .alpha(if (enabled) 1f else DIMMED_PLACE_ALPHA)
            .background(if (chosen) Theme.colours.chosen else Color.Transparent)
            .selectable(selected = chosen, enabled = enabled, role = role, onClick = onClick)
            .touchable(36.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(icon, if (chosen) Theme.colours.accent else Theme.colours.quiet, size = 18.dp)
        Words(name, Modifier.weight(1f), Theme.type.name)
        if (counting) {
            ToDoCountSpinner()
        } else {
            count?.takeIf { it > 0 }?.let { Words("$it", style = Theme.type.small, color = Theme.colours.quiet) }
        }
    }
}

/** The bar at the bottom of a small screen: the places that fit, and "More" for the rest. */
@Composable
internal fun PlacesBar(
    chosen: Place,
    more: Boolean,
    counts: PageRead<Map<Place, Int>>,
    onChoose: (Place) -> Unit,
    only: Place? = null,
    onMore: () -> Unit,
) {
    // Its names stay small in large type, as there are five of them (docs/v2/design/ui/look.md).
    val density = LocalDensity.current
    val numbers = (counts as? PageRead.Ready)?.value.orEmpty()
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1f))) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Place.entries.filter { it.onSmallScreens }.forEach { place ->
                val count = numbers[place]?.takeIf { it > 0 }?.let { " $it" }.orEmpty()
                val enabled = only == null || only == place
                PlaceTab(
                    place.title + count,
                    place.icon,
                    !more && chosen == place,
                    enabled,
                    counting = place == Place.TO_DO && counts is PageRead.Waiting,
                ) { onChoose(place) }
            }
            PlaceTab("More", Icon.MORE, more || !chosen.onSmallScreens, enabled = only == null, onClick = onMore)
        }
    }
}

@Composable
private fun PlaceTab(
    name: String,
    icon: Icon,
    chosen: Boolean,
    enabled: Boolean,
    counting: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .alpha(if (enabled) 1f else DIMMED_PLACE_ALPHA)
            .background(if (chosen) Theme.colours.chosen else Color.Transparent)
            .selectable(selected = chosen, enabled = enabled, role = Role.Tab, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Symbol(icon, if (chosen) Theme.colours.accent else Theme.colours.quiet, size = 18.dp)
        if (counting) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Words(name, style = Theme.type.small)
                ToDoCountSpinner()
            }
        } else {
            Words(name, style = Theme.type.small)
        }
    }
}

@Composable
private fun ToDoCountSpinner() {
    CircularProgressIndicator(
        modifier = Modifier.size(12.dp).semantics { contentDescription = "Counting To do items" },
        color = Theme.colours.quiet,
        strokeWidth = 2.dp,
    )
}
