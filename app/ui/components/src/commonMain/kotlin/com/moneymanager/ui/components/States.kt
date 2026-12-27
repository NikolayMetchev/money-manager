package com.moneymanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing

/** There is nothing here: why, and what to do about it. */
@Composable
fun Empty(
    message: String,
    modifier: Modifier = Modifier,
    actions: List<PageAction> = emptyList(),
) {
    Column(modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(10.dp)) {
        Words(message, style = Theme.type.name, color = Theme.colours.quiet)
        if (actions.isNotEmpty()) Actions(actions)
    }
}

/**
 * Something is being read or worked out. [done] is how far it is, from 0 to 1, where that is known; [stop] ends it.
 */
@Composable
fun Loading(
    modifier: Modifier = Modifier,
    what: String = "Loading",
    done: Float? = null,
    stop: PageAction? = null,
) {
    Column(modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Words(what, Modifier.weight(1f), Theme.type.small, Theme.colours.quiet)
            if (stop != null) TextAction(stop)
        }
        val bar = Modifier.fillMaxWidth()
        if (done == null) LinearProgressIndicator(bar) else LinearProgressIndicator({ done }, bar)
    }
}

/** What a preview or a save says until it is known. It can be left meanwhile. */
@Composable
fun WorkingOut(
    modifier: Modifier = Modifier,
    what: String = "Working out what this changes",
    stop: PageAction? = null,
) {
    Loading(modifier, what, stop = stop)
}

/** Something that couldn't be done, in the place where it would have been. */
@Composable
fun Problem(
    message: String,
    modifier: Modifier = Modifier,
    retry: PageAction? = null,
) {
    Verdict(Standing.DIFFERS, message, modifier, actions = listOfNotNull(retry))
}

/**
 * A line about the whole page, which is announced when it appears: that the database is locked, or "Saved" with
 * "Undo".
 */
@Composable
fun Notice(
    text: String,
    modifier: Modifier = Modifier,
    action: PageAction? = null,
    /** Stands before [action], such as where the news leads. */
    leads: PageAction? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(Theme.colours.chosen)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(text, Modifier.weight(1f))
        if (leads != null) TextAction(leads)
        if (action != null) TextAction(action)
    }
}
