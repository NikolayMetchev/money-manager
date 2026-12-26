package com.moneymanager.screens.why

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.why.Preview
import com.moneymanager.pages.why.WhyAction
import com.moneymanager.pages.why.WhyPages
import com.moneymanager.screens.parts.AskDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What a page of Why or History asks for. [ask] saves what changes only this payment, and otherwise shows what it would
 * do and waits for a yes. One thing is worked out at a time: [busy] says so, as it can take seconds.
 */
class Asking internal constructor(
    private val pages: WhyPages,
    private val transaction: Long,
    private val scope: CoroutineScope,
) {
    var busy by mutableStateOf(false)
        private set
    internal var preview by mutableStateOf<Preview?>(null)
        private set
    internal var refused by mutableStateOf<String?>(null)
        private set

    fun ask(action: WhyAction) =
        work {
            when (val result = pages.ask(transaction, action)) {
                WhyPages.Result.Saved -> Unit
                is WhyPages.Result.Ask -> preview = result.preview
                is WhyPages.Result.Refused -> refused = result.why
            }
        }

    internal fun confirm() {
        val confirmed = preview ?: return
        preview = null
        work { refused = confirmed.confirm() }
    }

    internal fun close() {
        preview = null
        refused = null
    }

    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } finally {
                busy = false
            }
        }
    }
}

@Composable
fun rememberAsking(
    pages: WhyPages,
    transaction: Long,
): Asking {
    val scope = rememberCoroutineScope()
    val asking = remember(pages, transaction) { Asking(pages, transaction, scope) }
    asking.preview?.let { preview ->
        AskDialog(
            preview.title,
            preview.lines,
            PageAction(preview.title) { asking.confirm() },
            PageAction("Cancel") { asking.close() },
        )
    }
    asking.refused?.let { why ->
        AskDialog(
            "It couldn't be done",
            listOf(why),
            PageAction("Close") { asking.close() },
            PageAction("Cancel") { asking.close() },
        )
    }
    return asking
}
