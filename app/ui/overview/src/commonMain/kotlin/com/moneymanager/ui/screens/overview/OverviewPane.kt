package com.moneymanager.ui.screens.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberMultipleBinaryFilePicker
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.Runs
import com.moneymanager.presenter.overview.Have
import com.moneymanager.presenter.overview.OverviewPages
import com.moneymanager.presenter.overview.Waiting
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.spending.RecentMonths
import com.moneymanager.presenter.spending.SpentCurrency
import com.moneymanager.ui.components.AmountText
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.forType
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent

/** From this width on, what waits and what there is are side by side. */
private val SIDE_BY_SIDE = 640.dp

private val AMOUNT_COLUMN = 130.dp
private val NAME_COLUMN = 140.dp
private val BAR_HEIGHT = 8.dp

@Composable
internal fun PaneScope.OverviewPane(
    pages: OverviewPages,
    runs: Runs,
    folders: Boolean,
) {
    val waiting by readCached("overview.waiting", pages, people) { pages.waiting(people) }
    val have by readCached("overview.have", pages, people) { pages.have(people) }
    val newest by readCached("overview.newestPayment", pages) { pages.newestPayment() }
    val spent by readCached("overview.spent", pages, people) { pages.spent(people) }
    val files =
        rememberMultipleBinaryFilePicker(listOf("*/*")) { picked ->
            if (picked.isNotEmpty()) {
                runs.addFiles(picked.map { SourceFile(it.location, it.bytes) })
                open(ReportRef)
            }
        }
    val adding =
        listOfNotNull(
            PageAction("Add files…", writes = true) { files.launch() },
            PageAction("Look for new", writes = true) {
                runs.lookForNew()
                open(ReportRef)
            }.takeIf { folders },
            PageAction("Download", writes = true) {
                runs.download()
                open(ReportRef)
            },
        )
    PageColumn {
        PageHeading("Overview", back = back)
        ReadContent(have) { has ->
            if (has.nothingAdded) {
                Empty("Nothing has been added yet. Add a file, choose a folder of statements, or connect a bank in Set-up.")
                Actions(adding)
                TextAction(PageAction("Go to Set-up") { goTo(Place.SET_UP) })
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val first: @Composable (Modifier) -> Unit = { modifier ->
                        Column(modifier) { ReadContent(waiting) { WaitingPart(it) } }
                    }
                    val second: @Composable (Modifier) -> Unit = { modifier ->
                        Column(modifier, Arrangement.spacedBy(10.dp)) {
                            HavePart(has)
                            ReadContent(newest) { date -> if (date != null) Words("Newest payment $date") }
                            Actions(adding)
                        }
                    }
                    if (maxWidth >= SIDE_BY_SIDE.forType()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                            first(Modifier.weight(1f))
                            second(Modifier.weight(1f))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            first(Modifier.fillMaxWidth())
                            second(Modifier.fillMaxWidth())
                        }
                    }
                }
                ReadContent(spent) { months -> if (months != null) SpentPart(months) }
            }
        }
    }
}

@Composable
private fun Actions(actions: List<PageAction>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        actions.forEachIndexed { index, action -> if (index == 0) PrimaryButton(action) else TextAction(action) }
    }
}

@Composable
private fun PaneScope.WaitingPart(waiting: Waiting) {
    Section("Waiting for you") {
        if (waiting.nothing) Empty("Everything has been understood")
        if (waiting.number > 0) {
            val number = if (waiting.number == 1) "1 question" else "${waiting.number} questions"
            LinkRow("$number in To do", onClick = { goTo(Place.TO_DO) })
            waiting.questions.forEach { question -> LinkRow(question.title, onClick = { open(question.ref) }) }
        }
        if (waiting.differing > 0) {
            val says =
                if (waiting.differing == 1) {
                    "1 statement balance doesn't agree"
                } else {
                    "${waiting.differing} statement balances don't agree"
                }
            LinkRow(says, onClick = { goTo(Place.CHECKS) })
        }
    }
}

@Composable
private fun PaneScope.HavePart(have: Have) {
    Section("What you have") {
        have.totals.forEach { total -> AmountText(total, Modifier.fillMaxWidth(), Theme.type.name, whole = true) }
        LinkRow(if (have.more > 0) "and ${have.more} more" else "Accounts", onClick = { goTo(Place.ACCOUNTS) })
    }
}

@Composable
private fun PaneScope.SpentPart(months: RecentMonths) {
    Section("What the money went on") {
        if (months.currencies.isEmpty()) Empty("Nothing to show yet")
        months.currencies.forEach { currency -> CurrencyPart(months, currency) }
        months.leftOut.forEach { Remark(it) }
    }
}

/** What one currency did. There is never a total over currencies, and no bar compares one currency with another. */
@Composable
private fun PaneScope.CurrencyPart(
    months: RecentMonths,
    currency: SpentCurrency,
) {
    val month = months.month.title.substringBefore(' ')
    val before = months.before.title.substringBefore(' ')
    // A phone has no room for both months, so it has the month alone.
    val both = !Theme.smallScreen
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val nameWidth = minOf(NAME_COLUMN.forType(), maxWidth / 2)
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
            SpentRow(currency.symbol, nameWidth) {
                Words(month, Modifier.width(AMOUNT_COLUMN.forType()), Theme.type.small, Theme.colours.quiet)
                if (both) Words(before, Modifier.width(AMOUNT_COLUMN.forType()), Theme.type.small, Theme.colours.quiet)
            }
            SpentRow("Came in", nameWidth) {
                AmountText(currency.cameIn, Modifier.width(AMOUNT_COLUMN.forType()))
                if (both) AmountText(currency.cameInBefore, Modifier.width(AMOUNT_COLUMN.forType()))
            }
            SpentRow("Went out", nameWidth) {
                AmountText(currency.wentOut, Modifier.width(AMOUNT_COLUMN.forType()))
                if (both) AmountText(currency.wentOutBefore, Modifier.width(AMOUNT_COLUMN.forType()))
            }
            currency.lines.forEach { line ->
                SpentRow("   " + line.name, nameWidth, bar = line.bar) {
                    AmountText(line.now, Modifier.width(AMOUNT_COLUMN.forType()))
                    if (both) AmountText(line.before, Modifier.width(AMOUNT_COLUMN.forType()))
                }
            }
            LinkRow("All of it in Spending", onClick = { goTo(Place.SPENDING) })
        }
    }
}

@Composable
private fun SpentRow(
    name: String,
    nameWidth: Dp,
    bar: Float? = null,
    amounts: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Words(name, Modifier.width(nameWidth), maxLines = 1)
        amounts()
        Box(Modifier.weight(1f)) {
            if (bar != null) {
                Box(Modifier.fillMaxWidth(bar).height(BAR_HEIGHT).background(Theme.colours.accent))
            }
        }
    }
}
