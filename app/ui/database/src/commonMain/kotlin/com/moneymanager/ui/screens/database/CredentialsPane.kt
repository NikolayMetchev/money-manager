package com.moneymanager.ui.screens.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.presenter.database.CredentialsPages
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.remotestorage.sync.BackupState
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import kotlinx.coroutines.launch

@Composable
internal fun PaneScope.CredentialsPane(
    pages: CredentialsPages,
    outside: DatabaseOutside,
) {
    val state by pages.state.collectAsState()
    var failed by remember { mutableStateOf<String?>(null) }
    var changing by remember { mutableStateOf(false) }
    // The file that a person chose to use instead, until its password is typed.
    var another by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val card = pages.card(state)

    fun work(run: suspend () -> SaveOutcome<Preview>) {
        failed = null
        scope.launch {
            val done = run()
            if (done is SaveOutcome.Refused) failed = done.reason
        }
    }

    CredentialsPrompt(pages.vault)
    PageColumn {
        PageHeading("Credentials", back = back)
        Words(card.stands)
        card.file?.takeIf { outside.showsPaths }?.let { Remark(it) }
        Remark("Keys and sign-ins are kept in a file of their own, encrypted with a password, so that a new database keeps them.")
        failed?.let { Problem(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            when {
                card.unlocked -> TextAction(PageAction("Lock now") { work { pages.lock() } })
                card.exists -> TextAction(PageAction("Unlock") { work { pages.unlock() } })
                card.file != null -> TextAction(PageAction("Make one") { work { pages.unlock() } })
            }
            outside.chooseNew?.takeIf { card.unlocked }?.let { choose ->
                TextAction(
                    PageAction("Move…") {
                        scope.launch { choose("money-manager.credentials")?.let { work { pages.move(it) } } }
                    },
                )
            }
            outside.chooseVault?.let { choose ->
                TextAction(PageAction("Open another file…") { scope.launch { another = choose() } })
            }
        }
        card.holds?.let { holds ->
            Section("What is in it", aside = holds) {
                card.connections.forEach { Words(it) }
            }
            TextAction(PageAction("Change the password…") { changing = true })
        }
        if (card.exists) BackupSection(pages, ::work)
    }
    if (changing) {
        ChangePasswordDialog({ changing = false }) { password ->
            changing = false
            work { pages.changePassword(password) }
        }
    }
    another?.let { path ->
        var password by remember(path) { mutableStateOf("") }
        AppDialog("Open another file", onDismiss = { another = null }) {
            Form(
                PageAction("Use it", password.isNotEmpty()) {
                    another = null
                    work { pages.useAnother(path, password) }
                },
                { another = null },
            ) {
                Remark(path)
                PasswordInput(password, { password = it }, "Its password")
            }
        }
    }
}

@Composable
private fun BackupSection(
    pages: CredentialsPages,
    work: (suspend () -> SaveOutcome<Preview>) -> Unit,
) {
    val state = pages.backupState?.collectAsState()?.value ?: return
    if (state == BackupState.Off && !pages.canTurnOnBackup) return
    var asking by remember { mutableStateOf(false) }
    Section("Backup in the cloud") {
        Words(
            when (state) {
                BackupState.Off -> {
                    "Off"
                }

                BackupState.Waiting -> {
                    "On. It is compared when the file is unlocked"
                }

                BackupState.Working -> {
                    "Backing up…"
                }

                is BackupState.UpToDate -> {
                    if (state.joined) "Both had changed, so they were joined" else "Up to date"
                }

                is BackupState.NeedsPassword -> {
                    if (state.wrong) "That isn't the backup's password" else "The backup has another password, which joins the two"
                }

                is BackupState.NeedsSignIn -> {
                    state.why
                }

                is BackupState.Failed -> {
                    "Not backed up: ${state.why}"
                }
            },
        )
        if (state == BackupState.Off) Remark("The file is sent as it is, encrypted, and opens with the same password.")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state == BackupState.Off) {
            TextAction(PageAction("Turn on") { work { pages.turnOnBackup() } })
        } else {
            val ready = state != BackupState.Working
            if (state is BackupState.NeedsPassword) TextAction(PageAction("Type its password…", ready) { asking = true })
            if (state is BackupState.NeedsSignIn) TextAction(PageAction("Sign in", ready) { work { pages.signInToBackup() } })
            TextAction(PageAction("Back up now", ready) { work { pages.backUpNow() } })
            TextAction(PageAction("Stop backing up", ready) { work { pages.turnOffBackup() } })
        }
    }
    if (asking) {
        var password by remember { mutableStateOf("") }
        AppDialog("The backup's password", onDismiss = { asking = false }) {
            Form(
                PageAction("Join them", password.isNotEmpty()) {
                    asking = false
                    work { pages.backUpNow(password) }
                },
                { asking = false },
            ) {
                Remark("The file on this device then has that password too.")
                PasswordInput(password, { password = it }, "Its password")
            }
        }
    }
}

@Composable
private fun ChangePasswordDialog(
    onClose: () -> Unit,
    onChange: (String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    AppDialog("Change the password", onDismiss = onClose) {
        Form(PageAction("Change it", password.isNotEmpty() && password == again) { onChange(password) }, onClose) {
            PasswordInput(password, { password = it }, "New password")
            PasswordInput(
                again,
                { again = it },
                "New password again",
                error = "They aren't the same".takeIf { again.isNotEmpty() && again != password },
            )
            Remark("A forgotten password can't be got back.")
        }
    }
}
