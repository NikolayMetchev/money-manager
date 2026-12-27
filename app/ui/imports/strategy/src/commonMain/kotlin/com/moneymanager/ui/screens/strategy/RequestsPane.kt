package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.presenter.strategy.RuleList
import com.moneymanager.presenter.strategy.itemCount
import com.moneymanager.presenter.strategy.withRequestAdded
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.UprightRule

private enum class RequestPart(
    val title: String,
) {
    REQUESTS("Requests"),
    ITEMS("Items"),
    ASKED("Request"),
    ITEM("Item"),
}

/** The requests, how the chosen one is asked and read, and the record that it makes of the chosen item. */
@Composable
internal fun RequestsPane(
    state: EditorState,
    session: EditorSession,
    wide: Boolean,
) {
    if (wide) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f)) {
                Requests(state, session) {}
                Rule()
                Box(Modifier.weight(1f)) { Rows(state, session) {} }
            }
            UprightRule()
            Box(Modifier.weight(1.3f)) { ChosenRequest(state, session) }
            UprightRule()
            Box(Modifier.weight(1f)) { Record(state, session) }
        }
    } else {
        var part by rememberSaveable { mutableStateOf(RequestPart.REQUESTS) }
        Column(Modifier.fillMaxSize()) {
            Choices(RequestPart.entries, part, { part = it }, { it.title }, Modifier.padding(horizontal = 20.dp))
            when (part) {
                RequestPart.REQUESTS -> Requests(state, session) { part = RequestPart.ASKED }
                RequestPart.ITEMS -> Rows(state, session) { part = RequestPart.ITEM }
                RequestPart.ASKED -> ChosenRequest(state, session)
                RequestPart.ITEM -> Record(state, session) { part = RequestPart.ASKED }
            }
        }
    }
}

/** The requests in the order that they are asked, each with how many items the sample has of it. */
@Composable
private fun Requests(
    state: EditorState,
    session: EditorSession,
    onChosen: () -> Unit,
) {
    val draft = state.draft ?: return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(2.dp)) {
        draft.requests.forEachIndexed { index, request ->
            val items = state.itemCount(request.name)
            val says = items?.let { "$it ${if (it == 1) "item" else "items"}" }.orEmpty()
            val mark = if (index == state.request) "▸ " else ""
            LinkRow(
                "$mark${request.name}",
                says = says,
                onClick = {
                    session.chooseRequest(index)
                    onChosen()
                },
            )
        }
        TextAction(
            PageAction("Add a request") {
                session.change { it.withRequestAdded() }
                session.chooseRequest(draft.requests.size)
                onChosen()
            },
        )
    }
}

@Composable
private fun ChosenRequest(
    state: EditorState,
    session: EditorSession,
) {
    val draft = state.draft ?: return
    val request = draft.requests.getOrNull(state.request) ?: return
    var asked by rememberSaveable(state.request) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Folded(
            "How it is asked",
            asked || state.problems.any { it.path.startsWith("requests[${state.request}].") && ".rules" !in it.path },
            { asked = it },
            says = "${request.method} ${request.path}",
        ) {
            RequestSettings(state, session, state.request)
        }
        Heading("Rules")
        RuleListEditor(state, session, RuleList.Request(state.request))
    }
}
