package com.moneymanager.screens.strategy

import androidx.compose.runtime.Composable
import com.moneymanager.core.model.SourceKey
import com.moneymanager.pages.frame.AddStrategyRef
import com.moneymanager.pages.frame.PageRef
import com.moneymanager.pages.frame.StrategyRef
import com.moneymanager.pages.strategy.EditorPages
import com.moneymanager.pages.strategy.EditorSession
import com.moneymanager.screens.frame.PaneContent
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.frame.Screens
import kotlinx.coroutines.CoroutineScope

/**
 * The page of one strategy. Its draft is kept here while the person is elsewhere, so it is still there when they come
 * back. [scope] is where it is read and saved, on the thread that draws. [made] is told when a strategy that was
 * proposed for a file is saved.
 */
class StrategyScreens(
    private val pages: EditorPages,
    private val scope: CoroutineScope,
    /** Reads again the files that a saved strategy read. */
    private val readAgain: PaneScope.(Set<SourceKey>) -> Unit = {},
    private val made: PaneScope.(source: Long, strategy: String) -> Unit = { _, _ -> },
) : Screens {
    private val sessions = mutableMapOf<StrategyRef, EditorSession>()

    override fun page(ref: PageRef): PaneContent? =
        when (ref) {
            is StrategyRef -> ({ editor(ref) })
            is AddStrategyRef -> ({ AddStrategyPane(pages, ::forget) })
            else -> null
        }

    /** A strategy that is started anew leaves nothing of an earlier editor of its name. */
    private fun forget(name: String) {
        sessions.keys.filter { it.name.equals(name, ignoreCase = true) }.forEach { sessions.remove(it) }
    }

    @Composable
    private fun PaneScope.editor(ref: StrategyRef) {
        val session =
            sessions.getOrPut(ref) { EditorSession(pages, ref.name, ref.source, scope, allowColumns = ref.allowColumns) }
        EditorPane(
            session,
            ref,
            made = { name ->
                sessions.remove(ref)
                ref.source?.let { made(it, name) }
            },
            readAgain = readAgain,
            ledger = pages.ledger,
        ) { sessions.remove(ref) }
    }
}
