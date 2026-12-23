package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.moneymanager.pages.frame.StrategyRef
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.setup.SetupPage
import com.moneymanager.pages.setup.SetupPages
import com.moneymanager.pages.setup.SetupRef
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.ReadContent
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading

/** The strategies by name, each opening the editor. */
@Composable
internal fun PaneScope.StrategiesPane(pages: SetupPages) {
    val result by read(pages) { pages.strategies() }
    ReadContent(result) { names ->
        PageColumn {
            val catalogue = PageAction("From catalogue") { open(SetupRef(SetupPage.CATALOGUE)) }
            PageHeading("Strategies", actions = listOfNotNull(catalogue.takeIf { pages.catalogue != null }), back = back)
            if (names.isEmpty()) Empty("There are no strategies yet")
            names.forEach { name -> LinkRow(name, onClick = { open(StrategyRef(name)) }) }
        }
    }
}
