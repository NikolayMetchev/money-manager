package com.moneymanager.presenter.people

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.PersonId
import com.moneymanager.presenter.error.collectAsStateWithSchemaErrorHandling
import com.moneymanager.query.PersonDetails
import com.moneymanager.query.filterPeople
import kotlinx.coroutines.flow.Flow

/** The filters the person has typed on the people list; blank means "any". */
data class PeopleFilter(
    val nameText: String = "",
    val accountText: String = "",
)

sealed interface PeopleEvent {
    data class SetName(
        val text: String,
    ) : PeopleEvent

    data class SetAccount(
        val text: String,
    ) : PeopleEvent
}

/** What a people screen shows. [all] is everyone, whatever the filter; [displayed] is what the filter keeps. */
data class PeopleModel(
    val all: List<PersonDetails>,
    val displayed: List<PersonDetails>,
    val filter: PeopleFilter,
    /** The person the screen was opened on, shown whatever the filter until the filter is edited. */
    val scrollTarget: PersonId?,
    val eventSink: (PeopleEvent) -> Unit,
)

/**
 * The people list with live filters. Pass the snapshot flow remembered (`remember(query) { query.snapshot() }`):
 * it's collected once and re-filtered locally, so changing a filter never re-subscribes.
 */
@Composable
fun presentPeople(
    snapshots: Flow<List<PersonDetails>>,
    scrollToPersonId: PersonId? = null,
    initial: PeopleFilter = PeopleFilter(),
    onFilterChange: (PeopleFilter) -> Unit = {},
): PeopleModel {
    val all by snapshots.collectAsStateWithSchemaErrorHandling(initial = emptyList())
    var filter by remember { mutableStateOf(initial) }
    var scrollTarget by remember(scrollToPersonId) { mutableStateOf(scrollToPersonId) }
    val filterChanged by rememberUpdatedState(onFilterChange)

    val displayed = remember(all, filter, scrollTarget) { all.filterPeople(filter.nameText, filter.accountText, keep = scrollTarget) }

    val eventSink: (PeopleEvent) -> Unit =
        remember(scrollToPersonId) {
            { event ->
                scrollTarget = null
                filter =
                    when (event) {
                        is PeopleEvent.SetName -> filter.copy(nameText = event.text)
                        is PeopleEvent.SetAccount -> filter.copy(accountText = event.text)
                    }
                filterChanged(filter)
            }
        }

    return PeopleModel(
        all = all,
        displayed = displayed,
        filter = filter,
        scrollTarget = scrollTarget,
        eventSink = eventSink,
    )
}
