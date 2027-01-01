package com.moneymanager.ui.foundation

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.navigation.mouseButtonNavigation
import com.moneymanager.presenter.core.Appearance
import com.moneymanager.presenter.core.FilteredByPerson
import com.moneymanager.presenter.core.Location
import com.moneymanager.presenter.core.Navigation
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.PersonChoice
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.SearchRef
import com.moneymanager.presenter.core.filteredPeople
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.tasks.TaskManager
import com.moneymanager.ui.components.LocalAskingTasks
import com.moneymanager.ui.components.MoneyTheme
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.QueueEdit
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.SystemBack
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.UprightRule
import com.moneymanager.ui.components.Words
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The frame of the app: the places, what is open in the one that is chosen, the filter by person and the work that goes
 * on. [screens] draw the lists and pages. It opens at [opensWith], looking as [appearance] says, and [onOpen] hears of
 * each place gone to.
 *
 * [people] reads who can be filtered by, [rememberedPeople] is what was chosen last time, and [onPeople] hears what is
 * chosen now. [changes] gives a new value after every save, and pages are then read again. [header] is drawn above every
 * page, such as the line that says why nothing can be changed. [leadsTo] says where the end of a task of [tasks] leads.
 * [readDay] is sampled when the frame changes so date-sensitive reads are refreshed on a new day.
 */
@Composable
fun AppFrame(
    screens: List<Screens> = emptyList(),
    opensWith: Place = Place.FIRST,
    appearance: Appearance = Appearance.SYSTEM,
    people: suspend () -> List<PersonChoice> = { emptyList() },
    rememberedPeople: Set<Long>? = null,
    onPeople: (Set<Long>) -> Unit = {},
    changes: Flow<String> = emptyFlow(),
    tasks: TaskManager? = null,
    /** The page that the message ending a task leads to, such as the change that it saved. */
    leadsTo: (Long) -> PageRef? = { null },
    header: @Composable () -> Unit = {},
    onOpen: (Place) -> Unit = {},
    drops: @Composable (show: (PageRef) -> Unit) -> Modifier = { Modifier },
    required: RequiredPlace? = null,
    queueEdit: QueueEdit? = null,
    readDay: () -> String = { "" },
) {
    var navigation by remember(opensWith) { mutableStateOf(Navigation(Location(opensWith))) }
    var more by remember { mutableStateOf(false) }
    val states = rememberSaveableStateHolder()
    val revision by changes.collectAsState((changes as? StateFlow<String>)?.value.orEmpty())
    val reads = remember(changes, revision, readDay()) { PageReads() }
    val peopleRead by loadPage(reads, listOf("frame.people")) { people() }
    val everyone = (peopleRead as? PageRead.Ready)?.value.orEmpty()
    var chosenPeople by remember { mutableStateOf(rememberedPeople) }
    val filter = filteredPeople(chosenPeople, everyone)
    // The default filter depends on the people in the ledger. Wait before starting an expensive count.
    val ledgerCounts =
        if (peopleRead == PageRead.Waiting) {
            PageRead.Waiting
        } else {
            key(revision, filter) {
                val result by loadPage(reads, listOf("frame.counts", screens, filter)) {
                    screens.fold(emptyMap<Place, Int>()) { counts, part -> counts + part.counts(filter) }
                }
                result
            }
        }
    val pendingCounts = mutableMapOf<Place, Int>()
    for (place in Place.entries) {
        for (screen in screens) {
            pendingCounts[place] = (pendingCounts[place] ?: 0) + screen.pendingCount(place)
        }
    }
    val counts =
        if (ledgerCounts is PageRead.Ready) {
            PageRead.Ready(pendingCounts.mapValues { [place, pending] -> (ledgerCounts.value[place] ?: 0) + pending })
        } else {
            ledgerCounts
        }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }

    fun showOnly(chosen: Set<Long>) {
        chosenPeople = chosen
        onPeople(chosen)
    }

    fun moveTo(next: Navigation<Location>) {
        if (required != null) return
        if (navigation.current.place != next.current.place) onOpen(next.current.place)
        navigation = next
        more = false
    }

    fun back() {
        if (more) more = false else moveTo(navigation.back())
    }

    fun forward() = moveTo(navigation.forward())

    // The device's own way back, such as a phone's button. With nowhere to go it is left to the device, which leaves the app.
    SystemBack(enabled = required == null && (more || navigation.canGoBack), back = ::back)

    fun goTo(place: Place) = moveTo(navigation.open(Location(place)))

    val tour = LocalStartupTour.current
    LaunchedEffect(tour) { tour?.run(::goTo) }

    fun seeTask(task: Long): PageAction? =
        leadsTo(task)?.let { ref -> PageAction("See what changed") { moveTo(navigation.open(Location(Place.HISTORY).opened(0, ref))) } }

    // From wherever one is, so that going back returns there. A search that is already open is returned to.
    fun search() {
        val at = navigation.current.path.indexOf(SearchRef)
        val here = navigation.current
        moveTo(navigation.open(if (at < 0) here.opened(here.path.size, SearchRef) else here.copy(path = here.path.take(at + 1))))
    }

    val location = required?.let { Location(it.place) } ?: navigation.current
    val showMore = required == null && more
    val searching = !showMore && SearchRef in location.path
    val pageContent: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            // Search ignores whose things are shown, and so does what is opened from it.
            val filtered =
                SearchRef !in location.path &&
                    (location.place.filteredByPerson || location.path.any { it is FilteredByPerson })
            if (filtered && everyone.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.End) {
                    PeopleFilter(everyone, filter, onChoose = {
                        showOnly(it)
                    })
                }
            }
            (peopleRead as? PageRead.Failed)?.let { failed ->
                Box(Modifier.padding(horizontal = 20.dp)) { ReadContent(failed) {} }
            }
            Box(Modifier.weight(1f)) {
                Panes(location, states) { depth, first ->
                    val ref = location.path.getOrNull(depth - 1)
                    val scope =
                        PaneScope(
                            people = filter,
                            chosen = location.path.getOrNull(depth),
                            back =
                                if (first && depth > 0) {
                                    PageAction("Back") { moveTo(navigation.up(location.closed(depth))) }
                                } else {
                                    null
                                },
                            revision = revision,
                            reads = reads,
                            opens = { moveTo(navigation.open(location.opened(depth, it))) },
                            replaces = { moveTo(navigation.open(location.opened(maxOf(depth - 1, 0), it))) },
                            replacesOpener = { moveTo(navigation.open(location.opened(maxOf(depth - 2, 0), it))) },
                            goes = ::goTo,
                            narrows = ::showOnly,
                            closes = { if (depth > 0) moveTo(navigation.up(location.closed(depth))) },
                        )
                    val pane = if (ref == null) screens.list(location.place) else screens.page(ref)
                    pane(scope)
                }
            }
        }
    }

    val content: @Composable (Modifier) -> Unit = { modifier ->
        if (required == null) pageContent(modifier) else Box(modifier) { required.content() }
    }

    MoneyTheme(appearance) {
        // Keys reach the frame only while something in it has the focus, which the page that had it may have taken
        // along. Asked inside the theme, which composes what it holds late, so that what takes the focus is there.
        LaunchedEffect(location, more) {
            if (!focused) focus.requestFocus()
        }
        // What is dropped is shown beside the list of the place where one is, and going back returns there.
        val dropped = if (required == null) drops { ref -> moveTo(navigation.open(navigation.current.opened(0, ref))) } else Modifier
        val offered = tasks?.takeIf { required == null }
        val asking = offered?.let { rememberBackgroundAsking(it, queueEdit) }
        val pageTasks = offered?.let { rememberPageTasks(it) }
        CompositionLocalProvider(LocalBackgroundAsking provides asking, LocalAskingTasks provides pageTasks) {
            Surface(
                Modifier
                    .fillMaxSize()
                    .then(dropped)
                    .mouseButtonNavigation(onBack = ::back, onForward = ::forward)
                    .onPreviewKeyEvent { required == null && (it.navigates(::back, ::forward) || it.searches(::search)) }
                    .onFocusChanged { focused = it.hasFocus }
                    .focusRequester(focus)
                    .focusable(),
            ) {
                if (required == null) screens.forEach { it.overlay()?.invoke() }
                if (Theme.smallScreen) {
                    Column {
                        header()
                        Box(Modifier.weight(1f)) {
                            if (showMore) {
                                PlacesList(
                                    Place.entries.filterNot { it.onSmallScreens },
                                    location.place,
                                    searching = false,
                                    counts,
                                    ::goTo,
                                    ::search,
                                )
                            } else {
                                content(Modifier.fillMaxSize())
                            }
                        }
                        if (tasks != null) TaskStrip(tasks, interactive = required == null, leadsTo = ::seeTask)
                        Rule()
                        PlacesBar(location.place, showMore, counts, ::goTo, only = required?.place) { more = !more }
                    }
                } else {
                    Column {
                        header()
                        Row(Modifier.weight(1f)) {
                            PlacesList(Place.entries, location.place, searching, counts, ::goTo, ::search, only = required?.place)
                            UprightRule()
                            content(Modifier.weight(1f))
                        }
                        if (tasks != null) TaskStrip(tasks, interactive = required == null, leadsTo = ::seeTask)
                    }
                }
            }
        }
    }
}

/** Alt with an arrow goes back and forward, as in a browser. */
private fun KeyEvent.navigates(
    back: () -> Unit,
    forward: () -> Unit,
): Boolean {
    if (type != KeyEventType.KeyDown || !isAltPressed) return false
    when (key) {
        Key.DirectionLeft -> back()
        Key.DirectionRight -> forward()
        else -> return false
    }
    return true
}

private val SEARCH_KEYS = setOf(Key.K, Key.F)

/** Ctrl or Command with K, or with F, searches everything. */
private fun KeyEvent.searches(search: () -> Unit): Boolean {
    val command = type == KeyEventType.KeyDown && (isCtrlPressed || isMetaPressed)
    if (!command || key !in SEARCH_KEYS) return false
    search()
    return true
}

private fun List<Screens>.list(place: Place): PaneContent = firstNotNullOfOrNull { it.list(place) } ?: notBuilt(place.question)

private fun List<Screens>.page(ref: PageRef): PaneContent = firstNotNullOfOrNull { it.page(ref) } ?: notBuilt("This page")

private fun notBuilt(title: String): PaneContent =
    {
        PageColumn(Modifier.fillMaxWidth()) {
            PageHeading(title, back = back)
            Words("Not built yet", color = Theme.colours.quiet)
        }
    }
