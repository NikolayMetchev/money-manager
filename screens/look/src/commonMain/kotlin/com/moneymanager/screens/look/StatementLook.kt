@file:Suppress("MagicNumber") // Colours and sizes are the data itself.

package com.moneymanager.screens.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.pages.frame.Place

/** A. Paper and ink: a well-set bank statement. Serifs, hairlines and room; no boxes, and colour only where it says something. */
internal class StatementLook(
    faces: Typefaces,
) : Look(
        light =
            Palette(
                ground = Color(0xFFFAF7F0),
                sheet = Color(0xFFFFFDF8),
                chosen = Color(0xFFF0E9DA),
                rule = Color(0xFFD8CFBE),
                ink = Color(0xFF211C16),
                quiet = Color(0xFF665D50),
                accent = Color(0xFF1D5A44),
                onAccent = Color(0xFFFFFFFF),
                comesIn = Color(0xFF1D5A44),
                wrong = Color(0xFF96291D),
                wrongSheet = Color(0xFFF8E7DF),
                doubt = Color(0xFF754E00),
                doubtSheet = Color(0xFFF6EBCF),
            ),
        dark =
            Palette(
                ground = Color(0xFF191714),
                sheet = Color(0xFF211E1A),
                chosen = Color(0xFF2B2721),
                rule = Color(0xFF423C33),
                ink = Color(0xFFEFE8DB),
                quiet = Color(0xFFB0A696),
                accent = Color(0xFF93CDB3),
                onAccent = Color(0xFF0E2A1F),
                comesIn = Color(0xFF93CDB3),
                wrong = Color(0xFFF5A795),
                wrongSheet = Color(0xFF3B231D),
                doubt = Color(0xFFE5BE73),
                doubtSheet = Color(0xFF342A17),
            ),
        type =
            TypeScale(
                title = TextStyle(fontFamily = faces.display, fontWeight = FontWeight.SemiBold, fontSize = 25.sp, lineHeight = 31.sp),
                answer = TextStyle(fontFamily = faces.display, fontWeight = FontWeight.SemiBold, fontSize = 42.sp, lineHeight = 48.sp),
                longAnswer = TextStyle(fontFamily = faces.text, fontSize = 22.sp, lineHeight = 32.sp),
                heading = TextStyle(fontFamily = faces.display, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp),
                name = TextStyle(fontFamily = faces.text, fontSize = 15.sp, lineHeight = 21.sp),
                body = TextStyle(fontFamily = faces.text, fontSize = 14.sp, lineHeight = 21.sp),
                label = TextStyle(fontFamily = faces.figures, fontSize = 12.5.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"),
                amount = TextStyle(fontFamily = faces.text, fontSize = 15.sp, lineHeight = 21.sp),
                asset = TextStyle(fontFamily = faces.figures, fontSize = 11.5.sp, lineHeight = 21.sp),
            ),
        iconStroke = 1.5f,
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
                Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Words("Money Manager", type.heading, Modifier.width(152.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Symbol(Icon.SEARCH, colours.quiet, 17.dp)
                    Words("Search everything", type.body, color = colours.quiet)
                }
                Box(Modifier.weight(1f))
                PersonFilter()
                Words(LEFT_OUT, type.label.copy(textDecoration = TextDecoration.Underline), color = colours.quiet)
            }
            Rule(color = colours.ink)
            Row(Modifier.weight(1f)) {
                Column(Modifier.width(184.dp).padding(top = 20.dp)) {
                    Place.entries.forEach { PlaceLink(it, it == place) }
                }
                UprightRule()
                Column(
                    Modifier
                        .width(424.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp),
                ) {
                    list?.invoke()
                }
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
        Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(22.dp).background(if (chosen) colours.accent else Color.Transparent))
            Words(
                place.title,
                if (chosen) type.heading else type.name,
                Modifier.padding(start = 24.dp),
                if (chosen) colours.ink else colours.quiet,
            )
        }
    }

    @Composable
    private fun PersonFilter() {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Symbol(Icon.STAR, colours.accent, 16.dp)
            Words(PERSON, type.body, color = colours.accent)
            Symbol(Icon.DOWN, colours.accent, 13.dp)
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
                Modifier.fillMaxWidth().touchable(TOUCH).padding(top = 8.dp, start = 20.dp, end = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (page == null) {
                    PersonFilter()
                } else {
                    Symbol(Icon.BACK, colours.ink)
                    Words(place.title, type.body)
                }
                Box(Modifier.weight(1f))
                Symbol(Icon.SEARCH, colours.ink)
            }
            Box(Modifier.weight(1f)) {
                page?.invoke()
                if (page == null) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) { list?.invoke() }
                }
            }
            Rule(color = colours.ink)
            Row(Modifier.fillMaxWidth().height(64.dp)) {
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
        val color = if (chosen) colours.accent else colours.quiet
        Column(modifier.fillMaxHeight(), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
            Box(Modifier.width(36.dp).height(3.dp).background(if (chosen) color else Color.Transparent))
            Symbol(icon, color, 22.dp, Modifier.padding(top = 6.dp))
            BarLabel(title, type.label.copy(fontSize = 11.5.sp), color)
        }
    }

    @Composable
    override fun ListHeading(
        title: String,
        filters: List<String>,
    ) {
        Column(Modifier.padding(top = if (onPhone) 8.dp else 22.dp, bottom = 6.dp), Arrangement.spacedBy(4.dp)) {
            Words(title, type.title)
            if (onPhone) Words(LEFT_OUT, type.label.copy(textDecoration = TextDecoration.Underline), color = colours.quiet)
            if (filters.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    filters.forEach { filter ->
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Words(filter, type.label, color = colours.accent)
                            Symbol(Icon.DOWN, colours.accent, 11.dp)
                        }
                    }
                }
            }
        }
    }

    @Composable
    override fun Accounts(groups: List<AccountGroup>) {
        groups.forEach { group ->
            Words(group.title, type.heading, Modifier.padding(top = 14.dp, bottom = 5.dp))
            Rule(color = colours.ink)
            group.accounts.forEach { account ->
                AccountLine(account)
                Rule()
            }
        }
    }

    @Composable
    private fun AccountLine(account: Account) {
        NameAndAmounts(
            space = 14.dp,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .reachingOut(if (account.chosen && !onPhone) colours.chosen else Color.Transparent)
                    .touchable(44.dp)
                    .padding(vertical = 9.dp),
            amounts = { account.holdings.forEach { FigureText(it) } },
        ) {
            Words(account.name, type.name, Modifier.padding(bottom = 2.dp))
            Remark(account.standing, account.says)
        }
    }

    /** A ground that goes past the text on both sides, so that no figure moves out of its column. */
    private fun Modifier.reachingOut(color: Color) =
        drawBehind {
            val past = 8.dp.toPx()
            drawRect(color, Offset(-past, 0f), Size(size.width + past * 2, size.height))
        }

    /** What is settled is said quietly. What isn't has its sign and its colour as well. */
    @Composable
    private fun Remark(
        standing: Standing,
        says: String,
    ) {
        if (!standing.needsAttention) {
            Words(says, type.label, color = colours.quiet)
            return
        }
        val sign = standing.sign()
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Symbol(sign.icon, sign.color, 14.dp, Modifier.padding(top = 2.dp))
            Words(says, type.label, color = sign.color)
        }
    }

    @Composable
    override fun Lines(
        lines: List<Line>,
        earlier: String,
    ) {
        Column {
            if (earlier.isNotEmpty()) {
                Row(Modifier.padding(bottom = 5.dp)) {
                    Words("Transactions", type.heading, Modifier.weight(1f))
                    Words("Balance after", type.label, Modifier.padding(top = 5.dp), colours.quiet)
                }
            }
            Rule(color = colours.ink)
            lines.forEach { line ->
                when (line) {
                    is Line.Payment -> PaymentLine(line)
                    is Line.Statement -> StatementLine(line)
                }
                Rule()
            }
            if (earlier.isNotEmpty()) Words(earlier, type.body, Modifier.padding(top = 9.dp), colours.accent)
        }
    }

    @Composable
    private fun PaymentLine(line: Line.Payment) {
        Row(
            Modifier
                .fillMaxWidth()
                .reachingOut(if (line.chosen) colours.chosen else Color.Transparent)
                .touchable(38.dp)
                .padding(vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Words(line.date, type.label, Modifier.width(46.sp.asDp()).padding(top = 2.dp), colours.quiet)
            Column(Modifier.weight(1f)) {
                Words(line.title, type.name)
                Remark(line.standing, line.about)
            }
            Column(horizontalAlignment = Alignment.End) {
                line.amounts.forEach { FigureText(it) }
                if (line.fee.isNotEmpty()) Words(line.fee, type.label, Modifier.padding(end = 36.dp), colours.quiet)
            }
            if (line.after.isNotEmpty()) {
                Words(line.after, type.amount.copy(textAlign = TextAlign.End), Modifier.width(72.sp.asDp()), colours.quiet)
            }
        }
    }

    @Composable
    private fun StatementLine(line: Line.Statement) {
        Row(
            Modifier.fillMaxWidth().reachingOut(colours.wrongSheet).padding(vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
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
            modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (onPhone) 20.dp else 36.dp, vertical = if (onPhone) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (onPhone) 16.dp else 14.dp),
        ) { parts() }
    }

    @Composable
    override fun WhatItIs(
        title: String,
        facts: List<String>,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Words(title, type.title)
                Words(facts.joinToString("  ·  "), type.label, color = colours.quiet)
            }
            Words("Change", type.body, Modifier.touchable(31.dp).wrapContentHeight(), colours.accent)
        }
    }

    @Composable
    override fun Answer(
        figures: List<Figure>,
        about: String,
    ) {
        if (figures.size == 1 && !onPhone) {
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                FigureText(figures.single(), Modifier.alignByBaseline(), type.answer, type.name)
                Words(about, type.label, Modifier.alignByBaseline(), colours.quiet)
            }
            return
        }
        Column {
            val style = if (figures.size > 1) type.longAnswer else type.answer
            figures.forEach { FigureText(it, style = style, assetStyle = type.name, whole = true) }
            Words(about, type.label, Modifier.padding(top = 2.dp), colours.quiet)
        }
    }

    @Composable
    override fun VerdictPart(verdict: Verdict) {
        val sign = verdict.standing.sign()
        if (!verdict.standing.needsAttention) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Symbol(sign.icon, sign.color, 17.dp, Modifier.padding(top = 2.dp))
                Column {
                    Words(verdict.title, type.name, color = sign.color)
                    Words(verdict.reason, type.label, color = colours.quiet)
                }
            }
            return
        }
        Column(Modifier.background(sign.sheet)) {
            Rule(color = sign.color, thickness = 2.dp)
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Symbol(sign.icon, sign.color, 22.dp, Modifier.padding(top = 1.dp))
                Column(Modifier.weight(1f)) {
                    Words(verdict.title, type.heading, color = sign.color)
                    Words(verdict.reason, type.body)
                    Row(
                        Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Words(
                            verdict.putRight,
                            type.body,
                            Modifier
                                .background(colours.accent, RoundedCornerShape(2.dp))
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                            colours.onAccent,
                        )
                        Words(verdict.alternative, type.body.copy(textDecoration = TextDecoration.Underline))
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
        if (onPhone) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SideList("Gave", gave)
                SideList("Received", received)
            }
        } else {
            Row(Modifier.height(IntrinsicSize.Min)) {
                SideList("Gave", gave, Modifier.weight(1f).padding(end = 20.dp))
                UprightRule()
                SideList("Received", received, Modifier.weight(1f).padding(start = 20.dp))
            }
        }
    }

    @Composable
    private fun SideList(
        title: String,
        sides: List<Side>,
        modifier: Modifier = Modifier,
    ) {
        Column(modifier) {
            Words(title, type.heading, Modifier.padding(bottom = 5.dp))
            Rule(color = colours.ink)
            sides.forEachIndexed { index, side ->
                if (index > 0) Rule()
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(2.dp)) {
                    Words(side.account, type.name, color = colours.accent)
                    FigureText(side.figure, Modifier.align(Alignment.End), whole = true)
                    side.madeOf.forEach { [what, figure] -> PartOfAmount(what, figure, style = type.amount.copy(fontSize = 13.sp)) }
                    Words(side.according, type.label, color = colours.quiet)
                }
            }
        }
    }

    @Composable
    override fun FoldedPart(parts: List<Folded>) {
        Column {
            Rule(color = colours.ink)
            parts.forEach { part ->
                Row(
                    Modifier.fillMaxWidth().touchable(42.dp).padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Words(part.title, type.heading, Modifier.width(66.sp.asDp()))
                    Words(part.says, type.label, Modifier.weight(1f), colours.quiet)
                    Symbol(Icon.RIGHT, colours.quiet, 14.dp)
                }
                Rule()
            }
        }
    }
}
