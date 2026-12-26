package com.moneymanager.screens.todo

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.todo.ToDoLine
import com.moneymanager.pages.todo.ToDoPages
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Folded
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.Section
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words

/** Every question in its parts, or with [account] those about one account. */
@Composable
internal fun PaneScope.ToDoListPane(
    pages: ToDoPages,
    account: Long?,
) {
    val result by read(pages, people, account) { pages.list(people, account) }
    var putOffOpen by rememberSaveable { mutableStateOf(false) }
    ReadContent(result) { list ->
        LazyColumn(Modifier.padding(horizontal = if (Theme.smallScreen) 20.dp else 24.dp)) {
            item("heading") {
                val title = if (account == null) "To do" else "Questions about this account"
                val facts = if (list.number > 0) listOf("${list.number} waiting") else emptyList()
                PageHeading(title, facts = facts, back = back)
            }
            if (list.isEmpty) item("nothing") { Empty("Everything has been understood") }
            for (group in list.groups) {
                item("part ${group.part}") { Section(group.part.title, Modifier.padding(top = 14.dp), "${group.total}") {} }
                items(group.lines.size, { group.lines[it].ref.toString() }) { Line(group.lines[it]) }
                if (group.total > group.lines.size) {
                    item("more ${group.part}") {
                        Words(
                            "${group.total - group.lines.size} more follow as these are answered",
                            style = Theme.type.small,
                            color = Theme.colours.quiet,
                        )
                    }
                }
            }
            if (list.putOff.isNotEmpty()) {
                item("put off") {
                    Folded("Put off", putOffOpen, { putOffOpen = it }, Modifier.padding(top = 14.dp), "${list.putOff.size}") {
                        list.putOff.forEach { Line(it) }
                    }
                }
            }
            if (list.others > 0) {
                item("others") {
                    val words = if (list.others == 1) "1 more is" else "${list.others} more are"
                    Words("$words about other people's accounts", style = Theme.type.small, color = Theme.colours.quiet)
                }
            }
        }
    }
}

@Composable
private fun PaneScope.Line(line: ToDoLine) {
    ListRow(line.title, about = line.about, chosen = chosen == line.ref, onClick = { open(line.ref) })
}
