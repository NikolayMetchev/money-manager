@file:OptIn(ExperimentalWasmJsInterop::class)

package com.moneymanager.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.moneymanager.csvimporter.SourceFile
import com.moneymanager.ui.App
import com.moneymanager.ui.Session
import com.moneymanager.ui.components.offered
import kotlinx.coroutines.launch
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import kotlin.js.ExperimentalWasmJsInterop

/** The browser's back arrow, or a phone's back gesture, goes back a page rather than leaving the app. */
@Composable
internal fun BrowserBack(
    enabled: Boolean,
    back: () -> Unit,
) {
    val current = rememberUpdatedState(back)
    DisposableEffect(enabled) {
        val stop = if (enabled) holdBack { current.value() } else null
        onDispose { stop?.stop() }
    }
}

private external interface Held : JsAny {
    fun stop()
}

// One entry is added to the history, for the browser to take back, and is added again each time that it does. Stopping
// takes it away, unless the person has gone elsewhere meanwhile.
@Suppress("UnusedParameter")
private fun holdBack(back: () -> Unit): Held =
    js(
        """{
        history.pushState({ moneyManager: true }, "");
        const listener = function () {
            history.pushState({ moneyManager: true }, "");
            back();
        };
        window.addEventListener("popstate", listener);
        return {
            stop: function () {
                window.removeEventListener("popstate", listener);
                if (history.state && history.state.moneyManager) history.back();
            },
        };
    }""",
    )

/** Whether what mostly points at the page is a finger, as on a phone or a tablet. */
internal fun touchedByFingers(): Boolean = js("window.matchMedia('(pointer: coarse)').matches")

/** The browser asks before the tab is closed with changes that aren't in the cloud, or with something still going on. */
@Composable
internal fun WarnOnLeaving(
    app: App,
    session: Session,
) {
    val status by remember(app) { app.status() }.collectAsState(null)
    val tasks by session.tasks.tasks.collectAsState()
    val saves by remember(session) { session.saves.changes() }.collectAsState(session.saves.now())
    val reviews by remember(session) { session.pendingReviews() }.collectAsState(false)
    val unsaved = status?.changed == true || tasks.any { it.isRunning } || saves.busy || reviews
    DisposableEffect(unsaved) {
        val stop = if (unsaved) askBeforeLeaving() else null
        onDispose { stop?.stop() }
    }
}

private fun askBeforeLeaving(): Held =
    js(
        """{
        const listener = function (event) {
            event.preventDefault();
            event.returnValue = "";
        };
        window.addEventListener("beforeunload", listener);
        return { stop: function () { window.removeEventListener("beforeunload", listener); } };
    }""",
    )

/** Takes files that are dropped on the page, and hands them to [add]. Nothing is taken while nothing can be written. */
@Composable
internal fun fileDrops(add: (List<SourceFile>) -> Unit): Modifier {
    val added = rememberUpdatedState(add)
    val writable = rememberUpdatedState(offered(writes = true))
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        val stop =
            takeDrops { files ->
                if (writable.value) {
                    val read = (0 until files.length).mapNotNull { files[it] }.map { SourceFile(it.name, it.bytes.toByteArray()) }
                    scope.launch { added.value(read) }
                }
            }
        onDispose { stop.stop() }
    }
    return Modifier
}

private external interface Dropped : JsAny {
    val name: String
    val bytes: Int8Array
}

@Suppress("UnusedParameter")
private fun takeDrops(onDropped: (JsArray<Dropped>) -> Unit): Held =
    js(
        """{
        const over = function (event) { event.preventDefault(); };
        const drop = function (event) {
            event.preventDefault();
            const files = Array.from(event.dataTransfer ? event.dataTransfer.files : []);
            // A folder can't be read, and never stops the files beside it.
            Promise.all(files.map(function (file) {
                return file.arrayBuffer().then(
                    function (buffer) { return { name: file.name, bytes: new Int8Array(buffer) }; },
                    function () { return null; });
            })).then(function (read) {
                const found = read.filter(function (one) { return one !== null; });
                if (found.length > 0) onDropped(found);
            });
        };
        window.addEventListener("dragover", over);
        window.addEventListener("drop", drop);
        return {
            stop: function () {
                window.removeEventListener("dragover", over);
                window.removeEventListener("drop", drop);
            },
        };
    }""",
    )
