package com.moneymanager.ui.screens.strategy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.moneymanager.csvimporter.Marked
import com.moneymanager.domain.model.rules.FileKind
import com.moneymanager.domain.model.rules.TextRow
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.strategy.EditorSession
import com.moneymanager.presenter.strategy.EditorState
import com.moneymanager.presenter.strategy.RuleList
import com.moneymanager.presenter.strategy.TextLineView
import com.moneymanager.presenter.strategy.ruleFromLine
import com.moneymanager.query.PageBox
import com.moneymanager.query.PageLine
import com.moneymanager.query.PdfPlace
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.forType
import com.moneymanager.ui.screens.why.PdfPagePicture
import com.moneymanager.ui.screens.why.drawnPage

/** The lines of a PDF, or above a table, each with the rules that fit it. A chosen one shows what a rule can make of it. */
@Composable
internal fun Lines(
    state: EditorState,
    session: EditorSession,
) {
    val lines = state.reading?.lines.orEmpty()
    if (lines.isEmpty()) {
        Empty("There are no lines of text to show.", Modifier.padding(16.dp))
        return
    }
    var chosen by rememberSaveable(state.name) { mutableStateOf<Int?>(null) }
    val pdf = state.draft?.recognise?.kind == FileKind.PDF
    var paged by rememberSaveable(state.name) { mutableStateOf(false) }
    val file = session.sampleFile
    val shownLine = chosen?.let { lines.getOrNull(it) }?.takeIf { pdf && paged && file != null }
    val picture = drawnPage(file.hashCode().toLong(), shownLine?.marked()) { file?.bytes }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val missed = lines.count { it.missed }
        if (missed > 0) {
            item {
                val what = if (missed == 1) "1 line with an amount is" else "$missed lines with an amount are"
                Words("? $what caught by no rule", style = Theme.type.small, color = Theme.colours.doubt)
            }
        }
        itemsIndexed(lines) { index, line ->
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { chosen = index.takeIf { it != chosen } },
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val caught = state.list == RuleList.Text && state.rule in line.rules
                    val mark = if (line.missed) "?" else line.rules.joinToString { "${it + 1}" }
                    val marked = if (line.missed) Theme.colours.doubt else Theme.colours.accent
                    Words(mark, Modifier.width(28.dp.forType()), Theme.type.small, marked)
                    Words(line.text, Modifier.fillMaxWidth(), Theme.type.small, if (caught) Theme.colours.accent else Theme.colours.ink)
                }
                if (index == chosen) {
                    Line(line, session, pdf, paged) { paged = !paged }
                    picture?.let { PdfPagePicture(it) }
                }
            }
        }
    }
}

/** The page that [TextLineView] is on, with it marked. */
private fun TextLineView.marked(): PdfPlace {
    val marked = box?.let { PageBox(it.left, it.top, it.right, it.bottom) }
    return PdfPlace(page - 1L, "", listOf(PageLine(number.toLong(), text, marked, used = true)))
}

/** What was captured from a line, and the rule that can be made of it. */
@Composable
private fun Line(
    line: TextLineView,
    session: EditorSession,
    pdf: Boolean,
    paged: Boolean,
    onPage: () -> Unit,
) {
    var making by remember(line.text) { mutableStateOf(false) }
    Column(Modifier.padding(start = 36.dp, bottom = 8.dp), Arrangement.spacedBy(4.dp)) {
        line.captured.forEach { [name, value] -> Words("$name: $value", style = Theme.type.small, color = Theme.colours.quiet) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TextAction(PageAction("Make a rule from this line") { making = !making })
            if (pdf) TextAction(PageAction(if (paged) "Hide the page" else "Show page ${line.page}", run = onPage))
        }
        if (making) RuleFromLine(line.text, session) { making = false }
    }
}

/** Parts of a line are selected and named, one after another, and the rule captures them. */
@Composable
private fun RuleFromLine(
    text: String,
    session: EditorSession,
    onMade: () -> Unit,
) {
    var marked by remember(text) { mutableStateOf(emptyList<Marked>()) }
    var name by remember(text) { mutableStateOf("") }
    var row by remember(text) { mutableStateOf(TextRow.NEW) }
    var refused by remember(text) { mutableStateOf<String?>(null) }
    SelectPart(text) { span ->
        TextInput(name, { name = it }, "Call it", placeholder = "Date, Description, Amount", error = refused)
        TextAction(
            PageAction("Mark it", enabled = span != null && name.isNotBlank()) {
                span?.let { marked = marked + Marked(name.trim(), it) }
                name = ""
            },
        )
        marked.forEach { part ->
            Words("${part.name}: ${text.substring(part.span)}", style = Theme.type.small)
        }
        OneOf("It", TextRow.entries, row, { it.title }) { row = it }
        TextAction(
            PageAction("Make the rule", enabled = marked.isNotEmpty()) {
                refused = session.ruleFromLine(text, marked, row)
                if (refused == null) onMade()
            },
        )
    }
}

private val TextRow.title: String
    get() =
        when (this) {
            TextRow.NEW -> "starts a new row"
            TextRow.SAME -> "adds to the row above"
            TextRow.EVERY -> "goes to every row"
            TextRow.DOCUMENT -> "goes to every row of its document"
        }
