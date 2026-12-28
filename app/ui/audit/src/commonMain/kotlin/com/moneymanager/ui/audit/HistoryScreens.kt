package com.moneymanager.ui.audit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.core.ChangeRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.history.ChangePages
import com.moneymanager.presenter.history.HistoryPages
import com.moneymanager.presenter.history.HistorySettings
import com.moneymanager.presenter.history.UndoStep
import com.moneymanager.ui.foundation.PaneContent
import com.moneymanager.ui.foundation.Screens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** An undo that a person is looking at: of which change, and how far it has got. */
internal data class Undoing(
    val change: Long,
    /** Null while it is worked out. */
    val step: UndoStep? = null,
)

/**
 * The History place: all changes, and the page of each. The filters are [remembered], and [onFilters] hears of each
 * choice. An undo goes on in [scope], also when its page is left.
 */
class HistoryScreens(
    internal val pages: HistoryPages,
    internal val changes: ChangePages,
    private val scope: CoroutineScope,
    remembered: HistorySettings = HistorySettings(),
    private val onFilters: (HistorySettings) -> Unit = {},
) : Screens {
    internal var settings by mutableStateOf(remembered)
        private set

    internal var undoing by mutableStateOf<Undoing?>(null)
        private set

    internal fun filter(settings: HistorySettings) {
        this.settings = settings
        onFilters(settings)
    }

    internal fun undo(change: Long) {
        if (undoing?.let { it.step == null } == true) return
        work(change) { changes.previewUndo(change, confirm = ::confirmUndo, dismiss = ::dismissUndo) }
    }

    private fun confirmUndo() {
        val current = undoing ?: return
        val save = current.step?.save ?: return
        work(current.change, save)
    }

    internal fun dismissUndo() {
        undoing = null
    }

    private fun work(
        change: Long,
        step: suspend () -> UndoStep,
    ) {
        undoing = Undoing(change)
        scope.launch {
            undoing =
                Undoing(
                    change,
                    try {
                        step()
                    } catch (expected: IllegalArgumentException) {
                        UndoStep(refused = expected.message ?: "It couldn't be undone")
                    },
                )
        }
    }

    override fun list(place: Place): PaneContent? = if (place == Place.HISTORY) ({ HistoryListPane(this@HistoryScreens) }) else null

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is ChangeRef -> ({ ChangePane(this@HistoryScreens, ref) })
            else -> null
        }
}
