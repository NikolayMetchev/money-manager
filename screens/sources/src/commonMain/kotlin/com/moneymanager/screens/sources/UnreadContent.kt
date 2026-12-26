package com.moneymanager.screens.sources

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import com.moneymanager.pages.frame.StrategyRef
import com.moneymanager.pages.setup.SetupPage
import com.moneymanager.pages.setup.SetupRef
import com.moneymanager.pages.sources.ReportRef
import com.moneymanager.pages.sources.Runs
import com.moneymanager.pages.sources.UnreadFile
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.PickerButton
import com.moneymanager.screens.parts.PickerRow
import com.moneymanager.screens.parts.PickerRows
import com.moneymanager.screens.parts.Rule

/** What can be done with a file that nothing reads: how near it is to each strategy, and the ways to read it. */
internal fun PaneScope.unreadContent(
    unread: UnreadFile,
    runs: Runs,
    source: Long,
): LazyListScope.() -> Unit =
    {
        items(unread.near, key = { "near ${it.strategy}" }) { near ->
            ListRow(near.strategy, about = near.says)
            Rule()
        }
        if (!unread.readable) {
            // The usual case of a bank that changed its export, so it is offered first.
            items(unread.near.filter { it.onlyNewColumns }, key = { "allow ${it.strategy}" }) { near ->
                LinkRow(
                    "Allow its new columns in ${near.strategy}",
                    { open(StrategyRef(near.strategy, source, allowColumns = true)) },
                    writes = true,
                )
            }
        }
        if (!unread.readable) {
            item("published") {
                LinkRow("Look for a published strategy", { open(SetupRef(SetupPage.CATALOGUE)) })
            }
            item("make") {
                LinkRow("Make a strategy from this file", { open(StrategyRef(unread.newName, source)) }, writes = true)
            }
        }
        if (unread.readAs.isNotEmpty()) {
            item("read as") {
                PickerButton(
                    "Read it as…",
                    { query ->
                        PickerRows(
                            unread.readAs.filter { it.contains(query.trim(), ignoreCase = true) }.map { strategy ->
                                PickerRow(strategy) {
                                    runs.readAs(source, strategy)
                                    open(ReportRef)
                                }
                            },
                        )
                    },
                    writes = true,
                )
            }
        }
    }
