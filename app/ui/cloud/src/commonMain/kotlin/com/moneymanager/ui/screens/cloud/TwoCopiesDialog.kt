package com.moneymanager.ui.screens.cloud

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.status.CloudDone
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.status.CopyLine
import com.moneymanager.presenter.status.TwoCopies
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Words
import kotlinx.coroutines.launch

/** Which of the two a person keeps. [copy] is null for this device's. */
private data class Keep(
    val copy: CopyLine?,
)

/**
 * The choice between this device's copy and the cloud's (docs/v2/design/ui/wizard.md, "Two copies that differ"). Nothing
 * is chosen beforehand, and "Decide later" leaves the database as it is.
 */
@Composable
internal fun TwoCopiesDialog(
    pages: CloudPages,
    onClose: () -> Unit,
) {
    var copies by remember { mutableStateOf<TwoCopies?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<Keep?>(null) }
    var password by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        runCatchingCancellable { pages.twoCopies() }
            .onSuccess { copies = it }
            .onFailure { failed = it.message ?: "The cloud couldn't be reached" }
    }
    AppDialog("Two copies that differ", onDismiss = onClose) {
        val shown = copies
        if (shown == null) {
            failed?.let { Problem(it) } ?: Loading(what = "Looking in the cloud")
            TextAction(PageAction("Decide later", run = onClose))
            return@AppDialog
        }
        val needsChoice = shown.cloud.size > 1 || shown.changedHere
        val since = shown.since?.let { " since $it" }.orEmpty()
        Words(
            "This device and the cloud have both changed$since. They can't be put together. One is kept, and the other " +
                "is set aside as a file on this device.",
        )
        val options = shown.cloud.map(::Keep) + listOfNotNull(Keep(null).takeIf { shown.canKeepHere })
        if (needsChoice) {
            Choices(options, chosen, { chosen = it }, { keep -> keep.copy?.says ?: "Keep this device's" }, upright = true)
        }
        if (shown.changedHere) {
            Words("Changed here${shown.since?.let { " since $it" }.orEmpty()}:")
            shown.here.forEach { Remark(it) }
            Remark("Settings and strategies may differ too.")
        }
        failed?.let { Problem(it) }
        val keep = chosen ?: Keep(shown.cloud.firstOrNull()).takeIf { !needsChoice }
        val ready = keep != null && !busy && (!shown.needsPassword || password.isNotEmpty())
        Form(
            PageAction("Keep it", ready) {
                val kept = checkNotNull(keep)
                val typed = password.ifEmpty { null }
                busy = true
                failed = null
                scope.launch {
                    val done =
                        kept.copy?.let { pages.keepTheirs(it.copy, shown.cloud.size > 1, typed) }
                            ?: pages.keepMine(shown.cloud, typed)
                    busy = false
                    when (done) {
                        CloudDone.Done -> onClose()
                        CloudDone.WrongPassword -> wrong = true
                        CloudDone.Choose -> copies = pages.twoCopies()
                        is CloudDone.Failed -> failed = done.says
                    }
                }
            },
            onClose,
        ) {
            if (shown.needsPassword) {
                PasswordInput(
                    password,
                    {
                        password = it
                        wrong = false
                    },
                    "Password of the copy",
                    error = "That password doesn't open it".takeIf { wrong },
                )
            }
            TextAction(
                PageAction("Stop keeping a copy …") {
                    pages.stopKeeping()
                    onClose()
                },
            )
        }
        if (busy) Loading(what = "Working")
    }
}
