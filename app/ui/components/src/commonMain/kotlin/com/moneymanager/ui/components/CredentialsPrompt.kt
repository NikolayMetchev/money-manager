package com.moneymanager.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.parts.CredentialsQuestion
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.answer
import com.moneymanager.presenter.parts.canAnswer
import com.moneymanager.presenter.parts.credentialsQuestion
import kotlinx.coroutines.launch

/**
 * The device's dialog for picking a credentials file, which answers null when nothing was chosen. Null where a front
 * end has none, and then the path is typed.
 */
val LocalVaultChooser = compositionLocalOf<(suspend () -> String?)?> { null }

/**
 * Asks for the password of the credentials file whenever [vault] waits for it, or for a new one where there is no
 * file yet. Put it once at the app's root, so that whatever needs a secret can ask.
 */
@Composable
fun CredentialsPrompt(vault: CredentialVault) {
    val request by vault.unlockRequest.collectAsState()
    val state by vault.state.collectAsState()
    val waiting = credentialsQuestion(request?.reason, state) ?: return
    val scope = rememberCoroutineScope()
    var file by remember(waiting) { mutableStateOf(waiting.file) }
    var password by remember(waiting) { mutableStateOf("") }
    var again by remember(waiting) { mutableStateOf("") }
    var wrong by remember(waiting) { mutableStateOf<String?>(null) }
    var busy by remember(waiting) { mutableStateOf(false) }
    // Whether the person says which file, rather than the one that is remembered or offered.
    var another by remember(waiting) { mutableStateOf(false) }
    // Where a new file is offered, the person may have one already, somewhere else.
    val question =
        if (another && waiting is CredentialsQuestion.Create) {
            CredentialsQuestion.Unlock(waiting.reason, waiting.file)
        } else {
            waiting
        }
    val focus = remember { FocusRequester() }
    LaunchedEffect(waiting, another) { focus.requestFocus() }
    val choose = LocalVaultChooser.current

    val create = question is CredentialsQuestion.Create
    val ready = !busy && canAnswer(question, file, password, again)
    val submit = {
        if (ready) {
            busy = true
            wrong = null
            scope.launch {
                wrong = vault.answer(question, file, password)
                busy = false
            }
        }
    }
    val cancel = PageAction("Cancel", enabled = !busy) { vault.cancelUnlockRequest() }
    AppDialog(
        title = if (create) "Make a credentials file" else "Unlock your credentials",
        onDismiss = { if (!busy) vault.cancelUnlockRequest() },
        buttons = { DialogButtons(cancel, PageAction(if (create) "Create" else "Unlock", ready) { submit() }) },
    ) {
        Words(question.reason)
        if (create) {
            Words(
                "Your keys and sign-ins are kept in a file of their own, encrypted with this password. A forgotten " +
                    "password can't be got back.",
                style = Theme.type.small,
                color = Theme.colours.quiet,
            )
        }
        if (create || another) {
            TextInput(file, {
                file = it
                wrong = null
            }, "File")
        } else {
            Words(question.file, style = Theme.type.small, color = Theme.colours.quiet)
        }
        PasswordInput(
            password,
            {
                password = it
                wrong = null
            },
            "Password",
            error = wrong,
            focusRequester = focus,
            onSubmit = submit.takeUnless { create },
        )
        if (create) {
            PasswordInput(
                again,
                { again = it },
                "Password again",
                error = "The two aren't the same".takeIf { again.isNotEmpty() && again != password },
                onSubmit = submit,
            )
        }
        if (!another) {
            val label = if (create) "Open an existing file…" else "Open another file…"
            TextAction(
                PageAction(label, enabled = !busy) {
                    if (choose == null) {
                        another = true
                    } else {
                        scope.launch {
                            val chosen = choose() ?: return@launch
                            file = chosen
                            wrong = null
                            another = true
                        }
                    }
                },
                Modifier.border(1.dp, Theme.colours.accent, RoundedCornerShape(2.dp)).padding(horizontal = 12.dp),
            )
        }
    }
}
