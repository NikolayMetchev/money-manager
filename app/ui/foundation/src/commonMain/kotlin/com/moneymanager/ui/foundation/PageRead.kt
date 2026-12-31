package com.moneymanager.ui.foundation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import co.touchlab.kermit.Logger
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val logger = Logger.withTag("PageRead")

/** An error says no more than this of itself. */
private const val LONGEST_REASON = 500

/** How far reading what a page shows has got. */
sealed interface PageRead<out T> {
    data object Waiting : PageRead<Nothing>

    data class Ready<T>(
        val value: T,
    ) : PageRead<T>

    data class Failed(
        val reason: String,
        val tryAgain: () -> Unit,
    ) : PageRead<Nothing>
}

/**
 * Where a page is read: the open database's own dispatcher. The whole read goes there at once, as each statement would
 * otherwise go and come back by itself, which made a page of many statements several times as slow. Without one it is read
 * on the thread that draws, as in tests.
 */
val LocalReadDispatcher = staticCompositionLocalOf<CoroutineDispatcher?> { null }

/** Successful reads for one ledger revision. Accessed only by the composition and its effects. */
internal class PageReads {
    private val values = mutableMapOf<List<Any?>, PageRead.Ready<*>>()

    @Suppress("UNCHECKED_CAST")
    fun <T> get(key: List<Any?>): PageRead.Ready<T>? = values[key] as PageRead.Ready<T>?

    fun put(
        key: List<Any?>,
        value: PageRead.Ready<*>,
    ) {
        values[key] = value
    }
}

@Composable
fun <T> readPage(
    vararg keys: Any?,
    read: suspend () -> T,
): State<PageRead<T>> = loadPage(null, keys.toList(), read)

@Composable
internal fun <T> loadPage(
    cache: PageReads?,
    keys: List<Any?>,
    read: suspend () -> T,
): State<PageRead<T>> {
    var attempts by remember { mutableIntStateOf(0) }
    val dispatcher = LocalReadDispatcher.current
    val cached = cache?.get<T>(keys)
    return produceState<PageRead<T>>(cached ?: PageRead.Waiting, cache, keys, attempts) {
        val kept = cache?.get<T>(keys)
        if (kept != null) {
            value = kept
            return@produceState
        }
        if (value is PageRead.Failed) value = PageRead.Waiting
        value =
            try {
                PageRead
                    .Ready(if (dispatcher == null) read() else withContext(dispatcher) { read() })
                    .also {
                        coroutineContext.ensureActive()
                        cache?.put(keys, it)
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (expected: Exception) {
                logger.e(expected) { "Reading a page failed" }
                PageRead.Failed(shortened(expected.message ?: expected.toString())) { attempts++ }
            }
    }
}

internal fun shortened(text: String): String = if (text.length > LONGEST_REASON) text.take(LONGEST_REASON) + "..." else text

/** Shows [content] once [result] is there, and until then that it is being read, or why it couldn't be. */
@Composable
fun <T> ReadContent(
    result: PageRead<T>,
    content: @Composable (T) -> Unit,
) {
    when (result) {
        PageRead.Waiting -> {
            Loading(what = "Reading the database")
        }

        is PageRead.Failed -> {
            Verdict(
                Standing.DIFFERS,
                "This part of the database could not be read",
                reason = result.reason,
                actions = listOf(PageAction("Try again", run = result.tryAgain)),
            )
        }

        is PageRead.Ready -> {
            content(result.value)
        }
    }
}
