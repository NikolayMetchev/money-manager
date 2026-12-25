package com.moneymanager.screens.strategy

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
    private val made: PaneScope.(source: Long, strategy: String) -> Unit = { _, _ -> },
) : Screens {
    private val sessions = mutableMapOf<StrategyRef, EditorSession>()

    override fun page(ref: PageRef): PaneContent? =
        (ref as? StrategyRef)?.let { strategy ->
            {
                val session = sessions.getOrPut(strategy) { EditorSession(pages, strategy.name, strategy.source, scope) }
                EditorPane(session, strategy, made = { name ->
                    sessions.remove(strategy)
                    strategy.source?.let { made(it, name) }
                }) { sessions.remove(strategy) }
            }
        }
}
