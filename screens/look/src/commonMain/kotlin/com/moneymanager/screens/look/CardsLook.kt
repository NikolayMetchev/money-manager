@file:Suppress("MagicNumber") // Colours and sizes are the data itself.

package com.moneymanager.screens.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneymanager.pages.frame.Place

private val CARD = RoundedCornerShape(20.dp)
private val INNER = RoundedCornerShape(12.dp)
private val PILL = RoundedCornerShape(50)

/** C. A thing for each thing: rounded cards on a tinted ground, large friendly type, and a problem as a coloured card. */
internal class CardsLook(
    faces: Typefaces,
) : Look(
        light =
            Palette(
                ground = Color(0xFFE6EFEE),
                sheet = Color(0xFFFFFFFF),
                chosen = Color(0xFFC9E6E3),
                rule = Color(0xFFE0E8E7),
                ink = Color(0xFF12211F),
                quiet = Color(0xFF4A5B58),
                accent = Color(0xFF005B63),
                onAccent = Color(0xFFFFFFFF),
                comesIn = Color(0xFF00604A),
                wrong = Color(0xFF8A2610),
                wrongSheet = Color(0xFFFFDCD0),
                doubt = Color(0xFF614500),
                doubtSheet = Color(0xFFFFE9AE),
            ),
        dark =
            Palette(
                ground = Color(0xFF0D1514),
                sheet = Color(0xFF1A2523),
                chosen = Color(0xFF17484A),
                rule = Color(0xFF2C3937),
                ink = Color(0xFFE7F0EE),
                quiet = Color(0xFFABBBB7),
                accent = Color(0xFF8ADAD6),
                onAccent = Color(0xFF00363A),
                comesIn = Color(0xFF82DDBB),
                wrong = Color(0xFFFFB8A3),
                wrongSheet = Color(0xFF55210F),
                doubt = Color(0xFFFAD06C),
                doubtSheet = Color(0xFF453300),
            ),
        type =
            TypeScale(
                title = TextStyle(fontFamily = faces.display, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, lineHeight = 30.sp),
                answer = figures(faces, 40, FontWeight.ExtraBold),
                longAnswer = figures(faces, 23, FontWeight.Bold),
                heading = TextStyle(fontFamily = faces.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp),
                name = TextStyle(fontFamily = faces.text, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 20.sp),
                body = TextStyle(fontFamily = faces.text, fontSize = 15.sp, lineHeight = 21.sp),
                label = TextStyle(fontFamily = faces.text, fontSize = 13.5.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"),
                amount = figures(faces, 16, FontWeight.Bold),
                asset = TextStyle(fontFamily = faces.text, fontSize = 12.5.sp, lineHeight = 20.sp),
            ),
        iconStroke = 2.1f,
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
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(196.dp).fillMaxHeight(), Arrangement.spacedBy(2.dp)) {
                Words("Money Manager", type.heading.copy(fontWeight = FontWeight.ExtraBold), Modifier.padding(start = 14.dp, top = 8.dp))
                Row(
                    Modifier
                        .padding(vertical = 14.dp)
                        .fillMaxWidth()
                        .height(44.dp)
                        .background(colours.sheet, PILL)
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(Icon.SEARCH, colours.quiet, 18.dp)
                    Words("Search everything", type.label, color = colours.quiet)
                }
                Place.entries.forEach { PlaceLink(it, it == place) }
            }
            Column(
                Modifier
                    .width(416.dp)
                    .fillMaxHeight()
                    .clip(CARD)
                    .verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(8.dp),
            ) { list?.invoke() }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(CARD)
                    .background(colours.sheet),
            ) { page?.invoke() }
        }
    }

    @Composable
    private fun PlaceLink(
        place: Place,
        chosen: Boolean,
    ) {
        val color = if (chosen) colours.onAccent else colours.ink
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .background(if (chosen) colours.accent else Color.Transparent, PILL)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(place.icon, color)
            Words(place.title, if (chosen) type.name else type.body, Modifier.weight(1f), color)
            if (place == Place.TO_DO) Badge("4")
        }
    }

    @Composable
    private fun Badge(text: String) {
        Words(
            text,
            type.label.copy(fontWeight = FontWeight.Bold),
            Modifier.background(colours.doubtSheet, PILL).padding(horizontal = 9.dp, vertical = 2.dp),
            colours.doubt,
        )
    }

    @Composable
    private fun PhoneFrame(
        place: Place,
        list: (@Composable () -> Unit)?,
        page: (@Composable () -> Unit)?,
    ) {
        Column(Modifier.fillMaxSize().background(if (page == null) colours.ground else colours.sheet)) {
            if (page != null) {
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(Icon.BACK, colours.ink, 22.dp)
                    Words(place.title, type.body, Modifier.weight(1f))
                    Symbol(Icon.SEARCH, colours.ink, 22.dp)
                }
            }
            Box(Modifier.weight(1f)) {
                page?.invoke()
                if (page == null) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        Arrangement.spacedBy(8.dp),
                    ) { list?.invoke() }
                }
            }
            Row(Modifier.fillMaxWidth().height(72.dp).background(colours.sheet)) {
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
            modifier.fillMaxHeight(),
            Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.width(52.dp).height(30.dp).background(if (chosen) colours.accent else Color.Transparent, PILL),
                Alignment.Center,
            ) { Symbol(icon, if (chosen) colours.onAccent else colours.quiet) }
            val style = type.label.copy(fontSize = 12.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
            BarLabel(title, style, if (chosen) colours.accent else colours.quiet)
        }
    }

    @Composable
    override fun ListHeading(
        title: String,
        filters: List<String>,
    ) {
        Column(Modifier.padding(start = 4.dp, top = if (onPhone) 14.dp else 4.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Words(title, type.title, Modifier.weight(1f))
                if (onPhone) Symbol(Icon.SEARCH, colours.ink, 24.dp, Modifier.padding(end = 8.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.touchable(36.dp).background(colours.chosen, PILL).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(Icon.STAR, colours.accent, 17.dp)
                    Words(PERSON, type.name)
                    Symbol(Icon.DOWN, colours.ink, 13.dp)
                }
                Words(LEFT_OUT, type.label, color = colours.quiet)
            }
            if (filters.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    filters.forEach { filter ->
                        Row(
                            Modifier.touchable(32.dp).background(colours.sheet, PILL).padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Words(filter, type.label)
                            Symbol(Icon.DOWN, colours.quiet, 11.dp)
                        }
                    }
                }
            }
        }
    }

    @Composable
    override fun Accounts(groups: List<AccountGroup>) {
        groups.forEach { group ->
            Words(group.title, type.heading, Modifier.padding(start = 4.dp, top = 6.dp))
            group.accounts.forEach { AccountCard(it) }
        }
    }

    @Composable
    private fun AccountCard(account: Account) {
        val chosen = account.chosen && !onPhone
        Column(
            Modifier
                .fillMaxWidth()
                .background(if (chosen) colours.chosen else colours.sheet, CARD)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Initial(account.keeper, account.standing)
                NameAndAmounts(12.dp, Modifier.weight(1f), amounts = { account.holdings.forEach { FigureText(it) } }) {
                    Words(account.name, type.name)
                    if (!account.standing.needsAttention) Words(account.says, type.label, color = colours.quiet)
                }
            }
            if (account.standing.needsAttention) Remark(account.standing, account.says)
        }
    }

    /** The first letter of who keeps the account, so that one bank's accounts are found together. */
    @Composable
    private fun Initial(
        keeper: String,
        standing: Standing,
    ) {
        Box(
            Modifier.size(36.dp).background(if (standing == Standing.UNEXPLAINED) colours.doubtSheet else colours.ground, INNER),
            Alignment.Center,
        ) {
            if (standing == Standing.UNEXPLAINED) {
                Symbol(Icon.QUESTION, colours.doubt)
            } else {
                Words(keeper.take(1), type.heading, color = colours.accent)
            }
        }
    }

    @Composable
    private fun Remark(
        standing: Standing,
        says: String,
        modifier: Modifier = Modifier,
    ) {
        val sign = standing.sign()
        Row(
            modifier.background(sign.sheet, INNER).padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Symbol(sign.icon, sign.color, 15.dp)
            Words(says, type.label, color = sign.color)
        }
    }

    @Composable
    override fun Lines(
        lines: List<Line>,
        earlier: String,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(if (earlier.isEmpty()) 8.dp else 0.dp)) {
            if (earlier.isNotEmpty()) {
                Row(Modifier.padding(bottom = 2.dp)) {
                    Words("Transactions", type.heading, Modifier.weight(1f).alignByBaseline())
                    Words("Amount, and balance after", type.label, Modifier.alignByBaseline(), colours.quiet)
                }
            }
            lines.forEach { line ->
                when (line) {
                    is Line.Payment -> {
                        PaymentCard(line, alone = earlier.isEmpty())
                    }

                    is Line.Statement -> {
                        Remark(
                            Standing.DIFFERS,
                            "${line.date}: ${line.says}. ${line.difference}",
                            Modifier.padding(vertical = 4.dp),
                        )
                    }
                }
            }
            if (earlier.isNotEmpty()) Words(earlier, type.name, Modifier.padding(vertical = 4.dp), colours.accent)
        }
    }

    @Composable
    private fun PaymentCard(
        line: Line.Payment,
        alone: Boolean,
    ) {
        val card =
            if (alone) {
                Modifier.background(if (line.chosen) colours.chosen else colours.sheet, CARD).padding(horizontal = 14.dp, vertical = 10.dp)
            } else {
                Modifier.padding(vertical = 4.dp)
            }
        Column(Modifier.fillMaxWidth().then(card), Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Words(line.date, type.label, Modifier.width(48.sp.asDp()).padding(top = 1.dp), colours.quiet)
                Column(Modifier.weight(1f)) {
                    Words(line.title, type.name)
                    if (!line.standing.needsAttention) {
                        Words(line.about, type.label, color = colours.quiet)
                    } else if (!alone) {
                        Remark(line.standing, line.about)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    line.amounts.forEach { FigureText(it) }
                    listOf(line.after, line.fee).filter { it.isNotEmpty() }.forEach {
                        Words(it, type.label, Modifier.padding(end = 6.dp + 30.sp.asDp()), colours.quiet)
                    }
                }
            }
            if (alone && line.standing.needsAttention) Remark(line.standing, line.about, Modifier.padding(start = 60.sp.asDp()))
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
                .padding(horizontal = if (onPhone) 16.dp else 28.dp, vertical = if (onPhone) 4.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { parts() }
    }

    @Composable
    override fun WhatItIs(
        title: String,
        facts: List<String>,
    ) {
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Words(title, type.title, Modifier.weight(1f).padding(top = if (onPhone) 9.dp else 4.dp))
                Pill("Change", colours.chosen, colours.ink)
            }
            Words(facts.joinToString("  ·  "), type.label, color = colours.quiet)
        }
    }

    @Composable
    private fun Pill(
        text: String,
        ground: Color,
        color: Color,
    ) {
        Box(
            Modifier
                .touchable(38.dp)
                .wrapContentHeight()
                .background(ground, PILL)
                .padding(horizontal = 18.dp, vertical = 9.dp),
        ) {
            Words(text, type.name, color = color)
        }
    }

    @Composable
    override fun Answer(
        figures: List<Figure>,
        about: String,
    ) {
        if (figures.size == 1 && !onPhone) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                FigureText(figures.single(), Modifier.alignByBaseline(), type.answer, type.heading)
                Words(about, type.label, Modifier.alignByBaseline(), colours.quiet)
            }
            return
        }
        Column {
            val style = if (figures.size > 1) type.longAnswer else type.answer
            figures.forEach { FigureText(it, style = style, assetStyle = type.heading, whole = true) }
            Words(about, type.label, color = colours.quiet)
        }
    }

    @Composable
    override fun VerdictPart(verdict: Verdict) {
        val sign = verdict.standing.sign()
        val attention = verdict.standing.needsAttention
        Row(
            Modifier.fillMaxWidth().background(if (attention) sign.sheet else colours.ground, CARD).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(34.dp).background(sign.color, CircleShape), Alignment.Center) {
                Symbol(sign.icon, if (attention) sign.sheet else colours.ground, 19.dp)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Words(verdict.title, type.heading, color = sign.color)
                Words(verdict.reason, type.body)
                if (verdict.putRight.isNotEmpty()) {
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill(verdict.putRight, colours.accent, colours.onAccent)
                        Pill(verdict.alternative, Color.Transparent, colours.ink)
                    }
                }
            }
        }
    }

    /** From, an arrow, to: a payment is something that moves. */
    @Composable
    override fun Sides(
        gave: List<Side>,
        received: List<Side>,
    ) {
        if (onPhone) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SideCards("From", gave)
                Arrow(Icon.ARROW_DOWN)
                SideCards("To", received)
            }
        } else {
            Row {
                SideCards("From", gave, Modifier.weight(1f))
                Arrow(Icon.ARROW_RIGHT, Modifier.padding(top = 26.dp))
                SideCards("To", received, Modifier.weight(1f))
            }
        }
    }

    @Composable
    private fun Arrow(
        icon: Icon,
        modifier: Modifier = Modifier,
    ) {
        Box(modifier.padding(4.dp).size(32.dp).background(colours.accent, CircleShape), Alignment.Center) {
            Symbol(icon, colours.onAccent, 18.dp)
        }
    }

    @Composable
    private fun SideCards(
        title: String,
        sides: List<Side>,
        modifier: Modifier = Modifier,
    ) {
        Column(modifier, Arrangement.spacedBy(8.dp)) {
            sides.forEach { side ->
                Column(Modifier.fillMaxWidth().background(colours.ground, CARD).padding(14.dp), Arrangement.spacedBy(3.dp)) {
                    Words("$title ${side.account}", type.name)
                    FigureText(side.figure, style = type.longAnswer.copy(fontSize = 19.sp), whole = true)
                    side.madeOf.forEach { [what, figure] -> PartOfAmount(what, figure, style = type.label) }
                    Words(side.according, type.label, color = colours.quiet)
                }
            }
        }
    }

    @Composable
    override fun FoldedPart(parts: List<Folded>) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            parts.forEach { part ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .touchable(TOUCH)
                        .background(colours.ground, CARD)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Words(part.title, type.name)
                    Words(part.says, type.label, Modifier.weight(1f), colours.quiet)
                    Symbol(Icon.DOWN, colours.quiet, 15.dp)
                }
            }
        }
    }
}

private fun figures(
    faces: Typefaces,
    size: Int,
    weight: FontWeight,
) = TextStyle(
    fontFamily = faces.figures,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * 1.25f).sp,
    fontFeatureSettings = "tnum",
)
