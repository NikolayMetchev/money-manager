package com.moneymanager.ui.foundation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.core.Location
import com.moneymanager.presenter.core.WholeWidth
import com.moneymanager.ui.components.UprightRule

/** From this width on, a list and the page of what is chosen in it are side by side. */
private val TWO_PANES_WIDTH = 740.dp

/**
 * The list or page [depth] steps into [location]'s path, with the key that keeps its scrolling and what is unfolded in
 * it while it is out of sight.
 */
internal fun paneKey(
    location: Location,
    depth: Int,
): String = location.path.take(depth).joinToString(prefix = "${location.place.name}/$depth/", separator = "/")

/**
 * The last page of [location], with the one it was opened from beside it where there is room: never more than two. [pane]
 * draws the one so many steps into the path, and is told whether it is the first in sight.
 */
@Composable
internal fun Panes(
    location: Location,
    states: SaveableStateHolder,
    pane: @Composable (depth: Int, first: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val last = location.path.size
        val beside = maxWidth >= TWO_PANES_WIDTH && location.path.lastOrNull() !is WholeWidth
        val first = if (beside) maxOf(last - 1, 0) else last
        Row(Modifier.fillMaxSize()) {
            for (depth in first..last) {
                val kept = paneKey(location, depth)
                // Keyed, so that a page that moves over to make room for the next one stays as it is.
                key(kept) {
                    if (depth > first) UprightRule()
                    Box(Modifier.weight(1f)) {
                        states.SaveableStateProvider(kept) { pane(depth, depth == first) }
                    }
                }
            }
        }
    }
}
