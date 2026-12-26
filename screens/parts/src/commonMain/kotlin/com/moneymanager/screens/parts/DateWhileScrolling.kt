package com.moneymanager.screens.parts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/** This many rows within [WITHIN_MILLIS] go by too quickly to be read. */
private const val FAST_ROWS = 8
private const val WITHIN_MILLIS = 250L

/** How long the date stays once the list has come to rest. */
private const val STAYS_MILLIS = 800L

/**
 * Says over [list] which date it has got to while it is scrolled fast. [dateOf] gives the date of the item with a key,
 * or null for one that has none, such as a heading; the first item in sight that has one is said.
 */
@Composable
fun DateWhileScrolling(
    state: LazyListState,
    dateOf: (Any) -> String?,
    modifier: Modifier = Modifier,
    list: @Composable () -> Unit,
) {
    var fast by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        val seen = ArrayDeque<Pair<Long, Int>>()
        snapshotFlow { state.firstVisibleItemIndex }.collect { index ->
            // A list that is put somewhere, such as at a payment it is opened at, isn't being scrolled.
            if (!state.isScrollInProgress) {
                seen.clear()
                return@collect
            }
            val now = withFrameMillis { it }
            seen.addLast(now to index)
            while (now - seen.first().first > WITHIN_MILLIS) seen.removeFirst()
            if (abs(index - seen.first().second) >= FAST_ROWS) fast = true
        }
    }
    LaunchedEffect(state, state.isScrollInProgress) {
        if (!state.isScrollInProgress) {
            delay(STAYS_MILLIS.milliseconds)
            fast = false
        }
    }
    Box(modifier, propagateMinConstraints = true) {
        list()
        if (fast) {
            val date by remember(state, dateOf) {
                derivedStateOf { state.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { dateOf(it.key) } }
            }
            date?.let { says ->
                Box(Modifier.matchParentSize(), Alignment.TopCenter) {
                    Words(
                        says,
                        Modifier
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Theme.colours.ink)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        color = Theme.colours.ground,
                    )
                }
            }
        }
    }
}
