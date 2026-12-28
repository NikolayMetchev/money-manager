package com.moneymanager.ui.screens.cloud

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.status.CloudDone
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.remotestorage.sync.CloseChoice
import com.moneymanager.remotestorage.sync.CloseQuestion
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Words
import kotlinx.coroutines.launch

/**
 * What to do with changes that the cloud hasn't, before the database is closed. [onCancel] keeps it open. [onClosed] is
 * called once it is closed, with what went wrong if something did.
 */
@Composable
fun CloseDialog(
    pages: CloudPages,
    question: CloseQuestion,
    onCancel: () -> Unit,
    onClosed: (problem: String?) -> Unit,
) {
    var upload by remember { mutableStateOf(true) }
    var remove by remember { mutableStateOf(pages.removeOnClose) }
    var password by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val changedThere = question.comparison?.standing?.locksWrites == true
    val asksPassword = upload && !changedThere && question.needsPassword

    fun close() {
        busy = "Closing"
        scope.launch {
            if (asksPassword) {
                busy = "Checking the password"
                val checked = pages.unlocks(password)
                if (checked != CloudDone.Done) {
                    wrong = true
                    busy = null
                    return@launch
                }
            }
            val sends = upload && !changedThere
            val keep = !(remove && sends)
            pages.removeOnClose = remove
            val problem =
                pages.close(CloseChoice(upload = sends, keepLocal = keep)) { busy = it.detail }
            busy = null
            onClosed(problem)
        }
    }

    AppDialog("Close ${question.name}", onDismiss = onCancel) {
        if (changedThere) {
            Words("This database was changed here and on another device.")
        } else {
            Words("There are changes here that the cloud hasn't.")
        }
        Form(
            PageAction("Close", busy == null && (!asksPassword || password.isNotEmpty()), run = ::close),
            onCancel,
        ) {
            if (changedThere) {
                TextAction(PageAction("Choose first") { choosing = true })
            } else {
                Choices(
                    listOf(true, false),
                    upload,
                    { upload = it },
                    { if (it) "Upload, then close" else "Close, and upload later" },
                    upright = true,
                )
                if (asksPassword) {
                    PasswordInput(
                        password,
                        {
                            password = it
                            wrong = false
                        },
                        "Password of the copy",
                        focusRequester = focus,
                        error = "That password doesn't open it".takeIf { wrong },
                    )
                    LaunchedEffect(Unit) { focus.requestFocus() }
                }
                TickBox("Remove it from this device after uploading", remove, { remove = it }, enabled = upload)
            }
        }
        busy?.let { Loading(what = it) }
    }
    if (choosing) {
        TwoCopiesDialog(pages) {
            choosing = false
            onCancel()
        }
    }
}
