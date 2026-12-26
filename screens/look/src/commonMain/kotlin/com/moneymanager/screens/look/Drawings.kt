package com.moneymanager.screens.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moneymanager.pages.frame.Place

/** The directions to choose from. U2 keeps the one that is chosen. */
enum class Direction(
    internal val look: (Typefaces) -> Look,
) {
    STATEMENT(::StatementLook),
    WORKBENCH(::WorkbenchLook),
    CARDS(::CardsLook),
}

/** The pages that every direction draws, at the size of the window or phone they are for. */
enum class Drawing(
    val width: Dp,
    val height: Dp,
    internal val screen: Screen,
    internal val page: @Composable () -> Unit,
) {
    ACCOUNTS_WINDOW(1280.dp, 800.dp, Screen.WINDOW, {
        LocalLook.current.Frame(Place.ACCOUNTS, list = { AccountsList() }, page = { AccountPageParts(Content.account) })
    }),
    TRANSACTION_WINDOW(1280.dp, 800.dp, Screen.WINDOW, {
        LocalLook.current.Frame(
            Place.TRANSACTIONS,
            list = { TransactionsList() },
            page = { TransactionPageParts(Content.hotel) },
        )
    }),
    ACCOUNTS_PHONE(390.dp, 844.dp, Screen.PHONE, {
        LocalLook.current.Frame(Place.ACCOUNTS, list = { AccountsList() }, page = null)
    }),
    TRADE_PHONE(390.dp, 844.dp, Screen.PHONE, {
        LocalLook.current.Frame(Place.TRANSACTIONS, list = null, page = { TransactionPageParts(Content.trade) })
    }),
    PAYMENT_PHONE(390.dp, 844.dp, Screen.PHONE, {
        LocalLook.current.Frame(Place.TRANSACTIONS, list = null, page = { TransactionPageParts(Content.saving) })
    }),
}

@Composable
fun Draw(
    direction: Direction,
    drawing: Drawing,
    dark: Boolean,
    typefaces: Typefaces,
) {
    val look = direction.look(typefaces)
    val palette = if (dark) look.dark else look.light
    CompositionLocalProvider(LocalLook provides look, LocalPalette provides palette, LocalScreen provides drawing.screen) {
        Box(Modifier.fillMaxSize().background(palette.ground)) { drawing.page() }
    }
}

@Composable
private fun AccountsList() {
    val look = LocalLook.current
    look.ListHeading(Place.ACCOUNTS.title, emptyList())
    look.Accounts(Content.accounts)
}

@Composable
private fun TransactionsList() {
    val look = LocalLook.current
    look.ListHeading(Place.TRANSACTIONS.title, Content.transactionFilters)
    look.Lines(Content.transactions, "")
}

// The parts of every page, in their order (docs/v2/design/ui/README.md, "What every page has").

@Composable
private fun AccountPageParts(page: AccountPage) {
    val look = LocalLook.current
    look.PageLayout(Modifier) {
        look.WhatItIs(page.title, page.facts)
        look.Answer(listOf(page.balance), page.asOf)
        look.VerdictPart(page.verdict)
        look.Lines(page.lines, page.earlier)
        look.FoldedPart(page.folded)
    }
}

@Composable
private fun TransactionPageParts(page: TransactionPage) {
    val look = LocalLook.current
    look.PageLayout(Modifier) {
        look.WhatItIs(page.title, page.facts)
        look.Answer(page.answer, page.rate)
        look.VerdictPart(page.verdict)
        look.Sides(page.gave, page.received)
        look.FoldedPart(page.folded)
    }
}
