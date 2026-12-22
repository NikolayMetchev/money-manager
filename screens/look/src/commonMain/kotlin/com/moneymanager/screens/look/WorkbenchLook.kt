@file:Suppress("MagicNumber") // Colours and sizes are the data itself.

package com.moneymanager.screens.look

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.pages.frame.Place

private val CORNER = RoundedCornerShape(4.dp)
private val EDGE = 16.dp

/** The decimal point and what follows it in a list, where every figure has its point in one place. */
private const val LIST_DECIMALS = 5

/** An amount longer than this has no room beside another column. */
private const val LONG_NUMBER = 13

/** B. An instrument: tables with headings, figures of one width with their points in line, and as much as fits. */
internal class WorkbenchLook(
    faces: Typefaces,
) : Look(
        light =
            Palette(
                ground = Color(0xFFFFFFFF),
                sheet = Color(0xFFF1F4F8),
                chosen = Color(0xFFE1EAFD),
                rule = Color(0xFFD5DBE3),
                ink = Color(0xFF111820),
                quiet = Color(0xFF525E6C),
                accent = Color(0xFF1C4ED0),
                onAccent = Color(0xFFFFFFFF),
                comesIn = Color(0xFF08684A),
                wrong = Color(0xFFB0241B),
                wrongSheet = Color(0xFFFDECEA),
                doubt = Color(0xFF7A4A00),
                doubtSheet = Color(0xFFFFF2D3),
            ),
        dark =
            Palette(
                ground = Color(0xFF11161C),
                sheet = Color(0xFF1A2129),
                chosen = Color(0xFF1F3050),
                rule = Color(0xFF2D3742),
                ink = Color(0xFFE5EAF0),
                quiet = Color(0xFF9DA9B7),
                accent = Color(0xFF94B7FF),
                onAccent = Color(0xFF0B1F4B),
                comesIn = Color(0xFF6FD6AF),
                wrong = Color(0xFFFFA59C),
                wrongSheet = Color(0xFF3A1C1B),
                doubt = Color(0xFFF1C267),
                doubtSheet = Color(0xFF332812),
            ),
        type =
            TypeScale(
                title = TextStyle(fontFamily = faces.text, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 25.sp),
                answer = TextStyle(fontFamily = faces.figures, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 34.sp),
                longAnswer = TextStyle(fontFamily = faces.figures, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
                heading = TextStyle(fontFamily = faces.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp),
                name = TextStyle(fontFamily = faces.text, fontSize = 13.5.sp, lineHeight = 18.sp),
                body = TextStyle(fontFamily = faces.text, fontSize = 13.sp, lineHeight = 18.sp),
                label = TextStyle(fontFamily = faces.text, fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum"),
                amount = TextStyle(fontFamily = faces.figures, fontSize = 13.sp, lineHeight = 18.sp),
                asset = TextStyle(fontFamily = faces.figures, fontSize = 12.sp, lineHeight = 18.sp),
            ),
        iconStroke = 1.75f,
    ) {
    @Composable
    override fun Frame(
        place: Place,
        list: (@Composable () -> Unit)?,
        page: (@Composable () -> Unit)?,
    ) {
        if (onPhone) PhoneFrame(place, list, page) else WindowFrame(place, list, page)
    }

    @Composable
    private fun WindowFrame(
        place: Place,
        list: (@Composable () -> Unit)?,
        page: (@Composable () -> Unit)?,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(colours.sheet)
                    .padding(horizontal = EDGE),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Words("Money Manager", type.heading, Modifier.width(144.dp))
                Row(
                    Modifier
                        .width(320.dp)
                        .height(30.dp)
                        .background(colours.ground, CORNER)
                        .border(1.dp, colours.quiet, CORNER)
                        .padding(horizontal = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(Icon.SEARCH, colours.quiet, 15.dp)
                    Words("Search everything", type.body, Modifier.weight(1f), colours.quiet)
                    Words("Ctrl K", type.label, color = colours.quiet)
                }
                Box(Modifier.weight(1f))
                Words(LEFT_OUT, type.label, color = colours.quiet)
                FilterBox(PERSON, Icon.STAR)
            }
            Rule()
            Row(Modifier.weight(1f)) {
                Column(
                    Modifier
                        .width(164.dp)
                        .fillMaxHeight()
                        .background(colours.sheet)
                        .padding(vertical = 8.dp),
                ) {
                    Place.entries.forEach { PlaceLink(it, it == place) }
                }
                UprightRule()
                Column(Modifier.width(500.dp).fillMaxHeight().verticalScroll(rememberScrollState())) { list?.invoke() }
                UprightRule()
                Box(Modifier.weight(1f)) { page?.invoke() }
            }
        }
    }

    @Composable
    private fun PlaceLink(
        place: Place,
        chosen: Boolean,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .padding(horizontal = 8.dp)
                .background(if (chosen) colours.chosen else Color.Transparent, CORNER)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(place.icon, if (chosen) colours.accent else colours.quiet, 17.dp)
            Words(place.title, if (chosen) type.heading else type.body, Modifier.weight(1f))
            if (place == Place.TO_DO) Words("4", type.label, color = colours.quiet)
        }
    }

    @Composable
    private fun FilterBox(
        text: String,
        icon: Icon? = null,
    ) {
        Row(
            Modifier
                .touchable(28.dp)
                .wrapContentHeight()
                .heightIn(min = 28.dp)
                .background(colours.ground, CORNER)
                .border(1.dp, colours.quiet, CORNER)
                .padding(horizontal = 9.dp, vertical = if (onPhone) 8.dp else 0.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Symbol(icon, colours.accent, 15.dp)
            Words(text, type.body)
            Symbol(Icon.DOWN, colours.quiet, 12.dp)
        }
    }

    @Composable
    private fun PhoneFrame(
        place: Place,
        list: (@Composable () -> Unit)?,
        page: (@Composable () -> Unit)?,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(colours.sheet)
                    .touchable(TOUCH)
                    .padding(horizontal = EDGE),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page != null) Symbol(Icon.BACK, colours.ink)
                Words(place.title, type.title.copy(fontSize = 17.sp), Modifier.weight(1f))
                Symbol(Icon.SEARCH, colours.ink)
            }
            Rule()
            Box(Modifier.weight(1f)) {
                page?.invoke()
                if (page == null) Column(Modifier.verticalScroll(rememberScrollState())) { list?.invoke() }
            }
            Rule()
            Row(Modifier.fillMaxWidth().height(58.dp).background(colours.sheet)) {
                phonePlaces.forEach { PhonePlace(it.icon, it.title, it == place, Modifier.weight(1f)) }
                PhonePlace(Icon.MORE, "More", false, Modifier.weight(1f))
            }
        }
    }

    @Composable
    private fun PhonePlace(
        icon: Icon,
        title: String,
        chosen: Boolean,
        modifier: Modifier,
    ) {
        Column(
            modifier.fillMaxHeight().background(if (chosen) colours.chosen else Color.Transparent),
            Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            Symbol(icon, if (chosen) colours.accent else colours.quiet, 20.dp)
            BarLabel(title, type.label.copy(fontSize = 11.5.sp), if (chosen) colours.accent else colours.quiet)
        }
    }

    @Composable
    override fun ListHeading(
        title: String,
        filters: List<String>,
    ) {
        if (onPhone) {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = EDGE, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                FilterBox(PERSON, Icon.STAR)
                Words(LEFT_OUT, type.label, color = colours.quiet)
            }
            return
        }
        Column(Modifier.padding(horizontal = EDGE, vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
            Words(title, type.title)
            if (filters.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { filters.forEach { FilterBox(it) } }
        }
    }

    /** The headings of a table's columns. A column without a width takes what the others leave. */
    @Composable
    private fun TableHeading(vararg columns: Pair<String, Dp?>) {
        Rule()
        Row(
            Modifier.fillMaxWidth().background(colours.sheet).padding(horizontal = EDGE, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            columns.forEachIndexed { index, [title, width] ->
                val style = type.label.copy(textAlign = if (width == null || index == 0) TextAlign.Start else TextAlign.End)
                Words(title, style, if (width == null) Modifier.weight(1f) else Modifier.width(width), colours.quiet)
            }
        }
        Rule()
    }

    @Composable
    override fun Accounts(groups: List<AccountGroup>) {
        val balance = 142.sp.asDp()
        val checked = 56.sp.asDp()
        if (!onPhone) TableHeading("Account" to null, "Balance" to balance, "Checked" to checked)
        groups.forEach { group ->
            Row(Modifier.fillMaxWidth().background(colours.sheet).padding(horizontal = EDGE, vertical = 6.dp)) {
                Words(group.title, type.heading)
            }
            Rule()
            group.accounts.forEach { account ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (account.chosen && !onPhone) colours.chosen else Color.Transparent)
                        .touchable(32.dp)
                        .padding(horizontal = EDGE, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NameAndAmounts(
                        space = 10.dp,
                        modifier = Modifier.weight(1f),
                        amounts = { account.holdings.forEach { PointInLine(it) } },
                    ) {
                        Words(account.name, type.name)
                        if (onPhone || account.standing.needsAttention) Remark(account.standing, account.says)
                    }
                    if (!onPhone) Checked(account, checked)
                }
                Rule()
            }
        }
    }

    @Composable
    private fun Checked(
        account: Account,
        width: Dp,
    ) {
        Words(
            account.checked.ifEmpty { "Never" },
            type.label.copy(textAlign = TextAlign.End),
            Modifier.width(width).padding(top = 1.dp),
            if (account.standing == Standing.DIFFERS) colours.wrong else colours.quiet,
        )
    }

    /** A figure with room after it for the decimals that others in the list have. */
    @Composable
    private fun PointInLine(figure: Figure) {
        val decimals = figure.number.substringAfter('.', "").let { if (it.isEmpty()) 0 else it.length + 1 }
        Row {
            Words(figure.number.take(figure.number.length - (decimals - LIST_DECIMALS).coerceAtLeast(0)), type.amount, maxLines = 1)
            Words(
                (if (decimals > LIST_DECIMALS) "…" else " ".repeat(LIST_DECIMALS + 1 - decimals)) + " ",
                type.amount,
                color = colours.quiet,
            )
            Words(figure.asset, type.asset, color = colours.quiet, maxLines = 1)
        }
    }

    @Composable
    private fun Remark(
        standing: Standing,
        says: String,
    ) {
        val sign = standing.sign()
        val color = if (standing.needsAttention) sign.color else colours.quiet
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (standing.needsAttention) Symbol(sign.icon, color, 13.dp, Modifier.padding(top = 1.dp))
            Words(says, type.label, color = color)
        }
    }

    @Composable
    override fun Lines(
        lines: List<Line>,
        earlier: String,
    ) {
        val ofOneAccount = earlier.isNotEmpty()
        val columns = !onPhone && ofOneAccount
        val amount = 82.sp.asDp()
        Column {
            if (columns) {
                TableHeading("Date" to 46.sp.asDp(), "Transaction" to null, "Out" to amount, "In" to amount, "Balance" to amount)
            } else {
                TableHeading("Date" to 46.sp.asDp(), "Transaction" to null, "Amount" to amount)
            }
            lines.forEach { line ->
                when (line) {
                    is Line.Payment -> PaymentRow(line, if (columns) amount else null)
                    is Line.Statement -> StatementRow(line)
                }
                Rule()
            }
            if (ofOneAccount) {
                Words(earlier, type.body, Modifier.padding(horizontal = EDGE, vertical = 8.dp), colours.accent)
            }
        }
    }

    @Composable
    private fun PaymentRow(
        line: Line.Payment,
        column: Dp?,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (line.chosen) colours.chosen else Color.Transparent)
                .touchable(32.dp)
                .padding(horizontal = EDGE, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Words(line.date, type.label, Modifier.width(46.sp.asDp()).padding(top = 1.dp), colours.quiet)
            Column(Modifier.weight(1f)) {
                Words(line.title, type.name)
                Remark(line.standing, line.about)
            }
            if (column == null) {
                Column(horizontalAlignment = Alignment.End) {
                    line.amounts.forEach { FigureText(it) }
                    if (line.fee.isNotEmpty()) Words(line.fee, type.label, Modifier.padding(end = 36.dp), colours.quiet)
                }
                return@Row
            }
            val figure = line.amounts.single()
            val end = type.amount.copy(textAlign = TextAlign.End)
            Column(Modifier.width(column)) {
                if (!figure.comesIn) Words(figure.number, end, Modifier.fillMaxWidth())
                if (line.fee.isNotEmpty()) {
                    Words(
                        line.fee,
                        type.label.copy(textAlign = TextAlign.End),
                        Modifier.fillMaxWidth(),
                        colours.quiet,
                    )
                }
            }
            Words(if (figure.comesIn) figure.number else "", end, Modifier.width(column), colours.comesIn)
            Words(line.after, end, Modifier.width(column))
        }
    }

    @Composable
    private fun StatementRow(line: Line.Statement) {
        Row(
            Modifier.fillMaxWidth().background(colours.wrongSheet).padding(horizontal = EDGE, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Words(line.date, type.label, Modifier.width(46.sp.asDp()), colours.wrong)
            Words(line.says, type.label, Modifier.weight(1f), colours.wrong)
            Words(line.difference, type.label, color = colours.wrong)
        }
    }

    @Composable
    override fun PageLayout(
        modifier: Modifier,
        parts: @Composable () -> Unit,
    ) {
        Column(
            modifier.verticalScroll(rememberScrollState()).padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { parts() }
    }

    @Composable
    override fun WhatItIs(
        title: String,
        facts: List<String>,
    ) {
        Row(Modifier.padding(horizontal = EDGE), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Words(title, type.title)
                Words(facts.joinToString("   |   "), type.label, color = colours.quiet)
            }
            Command("Change", filled = false)
        }
    }

    @Composable
    private fun Command(
        text: String,
        filled: Boolean,
    ) {
        Box(
            Modifier
                .touchable(28.dp)
                .wrapContentHeight()
                .background(if (filled) colours.accent else colours.ground, CORNER)
                .border(1.dp, if (filled) colours.accent else colours.quiet, CORNER)
                .padding(horizontal = 12.dp, vertical = if (onPhone) 8.dp else 5.dp),
        ) { Words(text, type.heading, color = if (filled) colours.onAccent else colours.ink) }
    }

    @Composable
    override fun Answer(
        figures: List<Figure>,
        about: String,
    ) {
        Column(Modifier.padding(horizontal = EDGE)) {
            val style = if (figures.size > 1) type.longAnswer else type.answer
            figures.forEach { FigureText(it, style = style, assetStyle = type.amount, whole = true) }
            Words(about, type.label, color = colours.quiet)
        }
    }

    @Composable
    override fun VerdictPart(verdict: Verdict) {
        val sign = verdict.standing.sign()
        Row(
            Modifier
                .padding(horizontal = EDGE)
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .background(sign.sheet),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(sign.color))
            Symbol(sign.icon, sign.color, 18.dp, Modifier.padding(top = 10.dp))
            Column(Modifier.weight(1f).padding(top = 9.dp, bottom = 10.dp, end = 12.dp), Arrangement.spacedBy(2.dp)) {
                Words(verdict.title, type.heading, color = sign.color)
                Words(verdict.reason, type.body)
                if (verdict.putRight.isNotEmpty()) {
                    Row(Modifier.padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Command(verdict.putRight, filled = true)
                        Command(verdict.alternative, filled = false)
                    }
                }
            }
        }
    }

    @Composable
    override fun Sides(
        gave: List<Side>,
        received: List<Side>,
    ) {
        val columns = !onPhone && (gave + received).all { it.figure.number.length <= LONG_NUMBER }
        val width = 122.sp.asDp()
        Column {
            if (columns) {
                TableHeading("Account" to null, "Out" to width, "In" to width)
            } else {
                TableHeading("Account" to null, "Out −, in +" to width)
            }
            (gave + received).forEach { side ->
                Column(Modifier.padding(horizontal = EDGE, vertical = 7.dp), Arrangement.spacedBy(3.dp)) {
                    Words(side.account, type.name, color = colours.accent)
                    SideRow(side.according, side.figure, if (columns) width else null, quiet = false)
                    side.madeOf.forEach { [what, figure] -> SideRow(what, figure, if (columns) width else null, quiet = true) }
                }
                Rule()
            }
        }
    }

    /** The amount of a side, or a part of it: indented, quieter, and with a line that ties it to the whole. */
    @Composable
    private fun SideRow(
        text: String,
        figure: Figure,
        column: Dp?,
        quiet: Boolean,
    ) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (quiet) UprightRule()
            Words(text, type.label, Modifier.weight(1f).padding(top = 1.dp), colours.quiet)
            val color =
                if (quiet) {
                    colours.quiet
                } else if (figure.comesIn) {
                    colours.comesIn
                } else {
                    colours.ink
                }
            val amount = @Composable { FigureText(figure, whole = true, color = color) }
            if (column == null) {
                Box(Modifier.weight(if (figure.number.length > LONG_NUMBER) 2f else 1f), Alignment.TopEnd) { amount() }
            } else {
                Box(Modifier.width(column), Alignment.TopEnd) { if (!figure.comesIn) amount() }
                Box(Modifier.width(column), Alignment.TopEnd) { if (figure.comesIn) amount() }
            }
        }
    }

    @Composable
    override fun FoldedPart(parts: List<Folded>) {
        Column {
            Rule()
            parts.forEach { part ->
                Row(
                    Modifier.fillMaxWidth().touchable(34.dp).padding(horizontal = EDGE, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(Icon.RIGHT, colours.quiet, 13.dp)
                    Words(part.title, type.heading, Modifier.width(52.sp.asDp()))
                    Words(part.says, type.label, Modifier.weight(1f), colours.quiet)
                }
                Rule()
            }
        }
    }
}
