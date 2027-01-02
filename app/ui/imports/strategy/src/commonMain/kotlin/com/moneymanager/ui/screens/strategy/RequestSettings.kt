package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.apiimporter.plan
import com.moneymanager.csvimporter.WINDOW_FORMAT_NAMES
import com.moneymanager.domain.model.rules.Paging
import com.moneymanager.domain.model.rules.PagingKind
import com.moneymanager.domain.model.rules.Request
import com.moneymanager.domain.model.rules.Value
import com.moneymanager.domain.model.rules.Window
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.presenter.strategy.RuleList
import com.moneymanager.presenter.strategy.ValueKind
import com.moneymanager.presenter.strategy.canMoveRequest
import com.moneymanager.presenter.strategy.names
import com.moneymanager.presenter.strategy.removeRequest
import com.moneymanager.presenter.strategy.sentence
import com.moneymanager.presenter.strategy.withRequest
import com.moneymanager.presenter.strategy.withRequestMoved
import com.moneymanager.presenter.strategy.withRequestRenamed
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.TickBox
import kotlin.time.Clock

private val METHODS = listOf("GET", "POST", "PUT", "DELETE")

/** How one request is asked: everything about it but its rules. */
@Composable
internal fun RequestSettings(
    state: EditorState,
    session: EditorSession,
    index: Int,
) {
    val strategy = state.draft ?: return
    val request = strategy.requests.getOrNull(index) ?: return
    val where = "requests[$index]"
    val problems = state.problems

    fun change(changed: Request) = session.change { it.withRequest(index, changed) }

    CompositionLocalProvider(LocalEditing provides Editing(state.names(RuleList.Request(index)), noun = "field")) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            LineName(request.name, { name ->
                session.change { it.withRequestRenamed(index, name) }
            }, "Request's name")
            Quiet("Responses that were kept under another name aren't read.")
            problems.at("$where.name")?.let { Quiet(it) }
            OneOf("Method", METHODS, request.method.uppercase(), { it }) { change(request.copy(method = it)) }
            TextInput(request.path, { change(request.copy(path = it)) }, "Path", error = problems.at("$where.path"))
            Names(
                "Paths it was once sent to, whose kept responses are its own",
                request.earlierPaths,
                emptyList(),
                "Add an earlier path",
            ) { change(request.copy(earlierPaths = it)) }
            ValuePairs("Query parameters", request.query, "Add a query parameter") { change(request.copy(query = it)) }
            ValuePairs("Form fields", request.form, "Add a form field") { change(request.copy(form = it)) }
            val above = strategy.requests.take(index).map { it.name }
            if (above.isNotEmpty() || request.forEach != null) {
                OneOf("Asked once for each item of", listOf(null) + above, request.forEach, { it ?: "nothing: asked once" }) {
                    change(request.copy(forEach = it))
                }
                problems.at("$where.for")?.let { Quiet(it) }
            }
            if (request.forEach != null || request.conditions.isNotEmpty()) {
                Heading("Ask if")
                ConditionsEditor(request.conditions) { change(request.copy(conditions = it)) }
            }
            if (request.forEach != null || request.closed.isNotEmpty()) {
                Heading("Closed if, and then asked only once more")
                ConditionsEditor(request.closed) { change(request.copy(closed = it)) }
                problems.at("$where.closed")?.let { Quiet(it) }
            }
            TextInput(
                request.items.orEmpty(),
                { change(request.copy(items = it.ifBlank { null })) },
                "Where the items are in the answer",
                placeholder = "The whole answer",
            )
            PagingForm(request.paging, problems.at("$where.paging")) { change(request.copy(paging = it)) }
            WindowForm(request, problems.at("$where.window")) { change(request.copy(window = it)) }
            NumberInput(
                request.every.takeIf { it != 0L },
                "Milliseconds at least between requests to this path",
                { change(request.copy(every = it ?: 0)) },
            )
            problems.at("$where.every")?.let { Quiet(it) }
            val plan = strategy.plan(request, Clock.System.now())
            request.window?.let { Quiet(it.sentence(plan)) }
            request.paging?.let { Quiet(it.sentence()) }
            plan.addresses.forEach { Quiet(it) }
            Heading("Worked if")
            ConditionsEditor(request.ok) { change(request.copy(ok = it)) }
            TickBox("Its answers are kept", request.keep, { change(request.copy(keep = it)) })
            TickBox("Signed", request.signed, { change(request.copy(signed = it)) })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(
                    PageAction("Ask it earlier", enabled = strategy.canMoveRequest(index, -1)) {
                        session.change { it.withRequestMoved(index, -1) }
                        session.chooseRequest(index - 1)
                    },
                )
                TextAction(
                    PageAction("Ask it later", enabled = strategy.canMoveRequest(index, 1)) {
                        session.change { it.withRequestMoved(index, 1) }
                        session.chooseRequest(index + 1)
                    },
                )
                TextAction(PageAction("Remove request") { session.removeRequest(index) })
            }
        }
    }
}

/** Pages are chosen by kind, which shows only the fields of that kind. */
@Composable
private fun PagingForm(
    paging: Paging?,
    error: String?,
    onChange: (Paging?) -> Unit,
) {
    OneOf("Pages", listOf(null) + PagingKind.entries, paging?.kind, { it.title() }) { kind ->
        onChange(
            kind?.let {
                if (paging?.kind == it) paging else Paging(it, send = paging?.send.orEmpty(), size = paging?.size)
            },
        )
    }
    error?.let { Quiet(it) }
    paging ?: return
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(6.dp)) {
        TextInput(paging.send, { onChange(paging.copy(send = it)) }, "Query parameter that asks for a page")
        if (paging.kind != PagingKind.OFFSET) {
            OptionalText(paging.read, "What in the answer gives the next page", { onChange(paging.copy(read = it)) })
        }
        NumberInput(paging.size?.toLong(), "Items on a page", { onChange(paging.copy(size = it?.toInt())) })
        OptionalText(paging.sizeParameter, "Query parameter that says the page size", { onChange(paging.copy(sizeParameter = it)) })
        when (paging.kind) {
            PagingKind.OFFSET -> {
                TickBox("Counted in pages rather than items", paging.pages, { onChange(paging.copy(pages = it)) })
            }

            PagingKind.TOKEN -> {
                TickBox("The token is a link", paging.link, { onChange(paging.copy(link = it)) })
                if (paging.link) {
                    Names("Parameters of the link to send", paging.linkQuery, emptyList(), "Add a parameter") {
                        onChange(paging.copy(linkQuery = it))
                    }
                }
                TickBox("The token comes percent-encoded", paging.decode, { onChange(paging.copy(decode = it)) })
            }

            PagingKind.LAST -> {
                NumberInput(paging.add.takeIf { it != 0L }, "Add to a numeric id", { onChange(paging.copy(add = it ?: 0)) })
                TickBox("A later download goes on from the last item", paging.resume, { onChange(paging.copy(resume = it)) })
            }

            PagingKind.OLDEST -> {
                TextInput(
                    paging.formats.joinToString(", "),
                    { typed -> onChange(paging.copy(formats = typed.split(",").map { it.trim() }.filter { it.isNotEmpty() })) },
                    "Formats of its time",
                )
                NumberInput(paging.add.takeIf { it != 0L }, "Add to a numeric time", { onChange(paging.copy(add = it ?: 0)) })
            }
        }
    }
}

private fun PagingKind?.title(): String =
    when (this) {
        null -> "one answer is everything"
        PagingKind.OFFSET -> "by offset"
        PagingKind.TOKEN -> "by token"
        PagingKind.LAST -> "after the last item"
        PagingKind.OLDEST -> "before the oldest item"
    }

/** Dates are asked for in windows, or not at all. */
@Composable
private fun WindowForm(
    request: Request,
    error: String?,
    onChange: (Window?) -> Unit,
) {
    val window = request.window
    TickBox("Asks for dates", window != null, { onChange(if (it) Window(from = "from", goBack = DEFAULT_GO_BACK) else null) })
    error?.let { Quiet(it) }
    window ?: return
    Column(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(6.dp)) {
        TextInput(window.from, { onChange(window.copy(from = it)) }, "Parameter of the first date")
        OptionalText(window.to, "Parameter of the last date", { onChange(window.copy(to = it)) })
        NumberInput(window.days?.toLong(), "Most days at once", { onChange(window.copy(days = it?.toInt())) }, "No limit")
        NumberInput(window.goBack.toLong(), "How many days back it goes", { onChange(window.copy(goBack = (it ?: 0).toInt())) })
        OneOf("Dates are written as", WINDOW_FORMAT_NAMES, window.format, { it }) { onChange(window.copy(format = it)) }
        NumberInput(
            window.overlap.toLong(),
            "How many days of the last download it asks again",
            { onChange(window.copy(overlap = (it ?: 0).toInt())) },
        )
        TickBox("Starts after the newest item's time", window.reached != null, { ticked ->
            onChange(window.copy(reached = Value.Time(Value.Text(""), listOf("milliseconds")).takeIf { ticked }))
        })
        window.reached?.let { time ->
            ValueEditor("The item's time", time, { onChange(window.copy(reached = it)) }, kind = ValueKind.TIME)
        }
        Heading("Pass a window over if")
        ConditionsEditor(window.skip) { onChange(window.copy(skip = it)) }
    }
}

private const val DEFAULT_GO_BACK = 365
