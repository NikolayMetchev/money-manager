package com.moneymanager.ui.screens.spending

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.accounts.AssetKey
import com.moneymanager.presenter.core.Memory
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.Remembered
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.spending.Period
import com.moneymanager.presenter.spending.SpendingCategoryRef
import com.moneymanager.presenter.spending.SpendingPages
import com.moneymanager.presenter.spending.UncategorisedGroupRef
import com.moneymanager.presenter.spending.UncategorisedRef
import com.moneymanager.presenter.transactions.TransactionPages
import com.moneymanager.ui.components.Notice
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer

/** What was looked at last in this database, and whether the charts are shown as tables. */
private val PERIOD = Remembered<Period?>("spending-period", Period.serializer().nullable, null)
private val TABLE = Remembered("spending-table", Boolean.serializer(), false)

/** What the pages of Spending share: the period and the currency that are looked at. */
internal class SpendingState(
    private val memory: Memory?,
) {
    private var chosenPeriod by mutableStateOf(memory?.get(PERIOD))
    private var table by mutableStateOf(memory?.get(TABLE) == true)

    var currency by mutableStateOf<AssetKey?>(null)

    /** Null until one was chosen: the month of the latest payment is shown then. */
    var period: Period?
        get() = chosenPeriod
        set(value) {
            chosenPeriod = value
            memory?.set(PERIOD, value)
        }

    var asTable: Boolean
        get() = table
        set(value) {
            table = value
            memory?.set(TABLE, value)
        }
}

/** The Spending place: a period, the page of a category, and the payments without one. */
class SpendingScreens(
    private val pages: SpendingPages,
    private val transactions: TransactionPages,
    memory: Memory? = null,
) : Screens {
    private val state = SpendingState(memory)

    override fun list(place: Place): PaneContent? = if (place == Place.SPENDING) ({ OverviewPane(pages, state) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is SpendingCategoryRef -> ({ CategoryPane(pages, state, ref.category, ref.day) })
            is UncategorisedRef -> ({ UncategorisedPane(pages, transactions, state, ref.allTime) })
            is UncategorisedGroupRef -> ({ UncategorisedGroupPane(pages, transactions, state, ref) })
            else -> null
        }
}

/** What has come of the saves: one that couldn't be done, and the undo of the last. */
@Composable
internal fun SaveNotices(pages: SpendingPages) {
    val saves by pages.saves.state.collectAsState()
    if (saves.saving.isNotEmpty()) Words("Saving", style = Theme.type.small, color = Theme.colours.quiet)
    for ([key, reason] in saves.refused) {
        Notice("Couldn't save $key: $reason", action = PageAction("Dismiss") { pages.saves.reopened(key) })
    }
    val saved = saves.saved
    if (saved?.undo != null) Notice("Saved ${saved.key}", action = PageAction("Undo", writes = true) { pages.saves.undo() })
}
