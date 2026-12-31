package com.moneymanager.ui.screens.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.matchesQuery
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.presenter.setup.SetupPages
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.FilterBar
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

@Composable
internal fun PaneScope.PeoplePane(
    pages: SetupPages,
    outside: SetupOutside?,
) {
    val result by readCached("settings.people.list", pages) { pages.people.list() }
    var find by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val asking = rememberAsking("people")
    val scope = rememberCoroutineScope()
    ReadContent(result) { people ->
        PageColumn {
            PageHeading("People", actions = listOf(PageAction("Add a person", writes = true) { adding = true }), back = back)
            FilterBar(find, { find = it }, "Find a person", Modifier.padding(vertical = 4.dp))
            if (people.isEmpty()) Empty("Nothing names an owner yet")
            people.filter { matchesQuery(find, it.name) }.forEach { person ->
                ListRow(
                    if (person.favourite) "★ ${person.name}" else person.name,
                    note = person.accounts,
                    chosen = chosen == PersonRef(person.id),
                    onClick = { open(PersonRef(person.id)) },
                )
            }
            NamesActions(pages, outside)
        }
    }
    if (adding) {
        TextDialog("Add a person", "Name", "Add", { adding = false }) { name ->
            asking.ask(onSaved = { scope.launch { pages.people.named(name)?.let { open(PersonRef(it)) } } }) {
                pages.people.add(name)
            }
        }
    }
}
