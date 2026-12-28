package com.moneymanager.ui.screens.importdirectory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.imports.SourcePages
import com.moneymanager.presenter.imports.Typing
import com.moneymanager.presenter.imports.TypingRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.query.PdfPlace
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextArea
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.why.drawnPage
import com.moneymanager.ui.screens.why.pdfPage

/** From this width on, the page is beside its text. */
private val BESIDE = 720.dp

/** The text of a PDF, line by line, beside its page, to type what couldn't be read. */
@Composable
internal fun PaneScope.TypingPage(
    pages: SourcePages,
    runs: Runs,
    ref: TypingRef,
) {
    val result by read(pages, ref.source) { pages.typing(ref.source, runs.typedDraft(ref.source)) }
    val side = if (Theme.smallScreen) 20.dp else 36.dp
    Column(Modifier.fillMaxSize().padding(horizontal = side, vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
        ReadContent(result) { typing ->
            if (typing == null) {
                PageHeading("This file is gone", back = back)
            } else {
                TypedText(pages, runs, ref.source, typing)
            }
        }
    }
}

@Composable
private fun PaneScope.TypedText(
    pages: SourcePages,
    runs: Runs,
    source: Long,
    typing: Typing,
) {
    var index by rememberSaveable(source) { mutableIntStateOf(0) }
    // What was changed here, by page: only those pages are typed, and the others stay as they were read.
    var edited by rememberSaveable(source) { mutableStateOf(emptyMap<Int, String>()) }
    val page = index.coerceIn(0, typing.pages.size - 1)

    fun textOf(at: Int) = edited[at] ?: typing.pages[at].joinToString("\n")

    fun typed(): Map<Int, List<String>> =
        (typing.typed + edited.filter { [at, text] -> text != typing.pages[at].joinToString("\n") }.keys)
            .associateWith { at -> textOf(at).lines().dropLastWhile { it.isBlank() } }
    PageHeading("Type what ${typing.name} says", back = back)
    Words("The strategy reads what is typed as if it had been printed. Only the pages that you change are typed.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PrimaryButton(
            PageAction("Read it", writes = true) {
                runs.type(source, typed())
                replace(ReportRef)
            },
        )
        if (typing.typed.isNotEmpty()) {
            TextAction(
                PageAction("Read the pages by themselves again", writes = true) {
                    runs.type(source, emptyMap())
                    replace(ReportRef)
                },
            )
        }
        if (typing.pages.size > 1) {
            Words("Page ${page + 1} of ${typing.pages.size}", style = Theme.type.heading)
            TextAction(PageAction("Previous page", page > 0) { index = page - 1 })
            TextAction(PageAction("Next page", page < typing.pages.size - 1) { index = page + 1 })
        }
    }
    if (page in typing.typed) Words("This page was typed by hand.", style = Theme.type.small, color = Theme.colours.quiet)
    val picture = drawnPage(source, PdfPlace(page.toLong(), "", emptyList())) { pages.fileBytes(source) }
    val text: @Composable (Modifier) -> Unit = { modifier ->
        TextArea(textOf(page), { edited = edited + (page to it) }, "The text of page ${page + 1}", modifier)
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = 8.dp)) {
        if (maxWidth >= BESIDE) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LazyColumn(Modifier.weight(1f).fillMaxHeight()) { picture?.let { pdfPage(it) } }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { text(Modifier) }
            }
        } else {
            // The text first: it is what is worked on, and the page is below it to look at.
            LazyColumn(Modifier.fillMaxSize()) {
                item("typed") { text(Modifier.padding(bottom = 12.dp)) }
                picture?.let { pdfPage(it) }
            }
        }
    }
}
