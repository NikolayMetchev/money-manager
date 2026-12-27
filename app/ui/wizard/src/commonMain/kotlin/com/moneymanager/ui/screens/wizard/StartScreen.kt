package com.moneymanager.ui.screens.wizard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.wizard.Opened
import com.moneymanager.presenter.wizard.StartPages
import com.moneymanager.remotestorage.sync.CloudDatabase
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.Words
import kotlinx.coroutines.launch

/**
 * Choosing a database (docs/v2/design/ui/wizard.md): before there is one. [chooseFile] and [chooseNew] are the device's
 * file dialogs, which answer null when nothing was chosen.
 */
@Composable
fun StartScreen(
    pages: StartPages,
    vault: CredentialVault,
    chooseFile: suspend () -> String?,
    chooseNew: (suspend () -> String?)?,
) {
    var busy by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var cloud by remember { mutableStateOf<List<CloudDatabase>?>(null) }
    var picked by remember { mutableStateOf<CloudDatabase?>(null) }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun open(
        what: String,
        work: suspend () -> Opened?,
    ) {
        busy = what
        failed = null
        scope.launch {
            // A file that was chosen may not be a database of this app.
            when (val opened = runCatchingCancellable { work() }.getOrElse { Opened.Failed(it.message ?: "It couldn't be opened") }) {
                Opened.WrongPassword -> {
                    wrong = true
                }

                is Opened.Failed -> {
                    picked = null
                    failed = opened.says
                }

                Opened.Done, null -> {
                }
            }
            busy = null
        }
    }

    CredentialsPrompt(vault)
    PageColumn(Modifier.fillMaxWidth()) {
        PageHeading("Money Manager")
        val removed = pages.isRemoved
        pages.gone?.takeUnless { removed }?.let { Problem("The database that was open last, $it, is no longer there.") }
        failed?.let { Problem(it) }
        busy?.let { Loading(what = it) }
        val idle = busy == null
        if (removed) {
            RestoreSection(pages.gone.orEmpty(), idle, wrong) { password -> open("Downloading") { pages.restore(password) } }
        }
        pages.version1?.let { old ->
            Section("From Money Manager 1") {
                Words("$old stays as it is, and Money Manager 1 still opens it. It isn't converted.")
                Words(
                    "Start a new database and add your files again. What APIs gave is downloaded again, as far back as each " +
                        "provider still goes, and what you typed is typed again.",
                )
            }
        }
        Section("Start a new database") {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                PrimaryButton(PageAction("Start", idle) { open("Making the database") { pages.start() } })
                Words("Kept in the app's own folder.", Modifier.weight(1f))
                chooseNew?.let { choose ->
                    TextAction(
                        PageAction("Somewhere else…", idle) {
                            open("Making the database") { choose()?.let { pages.startAt(it) } }
                        },
                    )
                }
            }
        }
        Section("Use one that you have") {
            if (pages.hasCloud) {
                LinkRow(
                    "Open from the cloud…",
                    onClick = {
                        if (idle) {
                            busy = "Looking in the cloud"
                            failed = null
                            scope.launch {
                                pages.browse().onSuccess { cloud = it }.onFailure { failed = it.message ?: "It couldn't be read" }
                                busy = null
                            }
                        }
                    },
                    says = "One that another device uploaded",
                )
            }
            LinkRow(
                "Open a file…",
                onClick = { if (idle) open("Opening") { chooseFile()?.let { pages.openFile(it) } } },
                says = "One that is on this device",
            )
        }
    }
    cloud?.let { databases ->
        CloudDialog(
            databases,
            picked,
            wrong,
            busy,
            onPick = {
                picked = it
                wrong = false
            },
            onClose = {
                cloud = null
                picked = null
                wrong = false
            },
        ) { database, password, copy ->
            open("Downloading") { pages.openFromCloud(database, password, copy) }
        }
    }
}

@Composable
private fun RestoreSection(
    location: String,
    idle: Boolean,
    wrong: Boolean,
    onRestore: (password: String) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    Section("Kept in the cloud") {
        Words("$location was removed from this device after it was uploaded.")
        PasswordInput(
            password,
            { password = it },
            "Password of the copy",
            error = "That password doesn't open it".takeIf { wrong },
        )
        PrimaryButton(PageAction("Download", idle && password.isNotEmpty()) { onRestore(password) })
    }
}

@Composable
private fun CloudDialog(
    databases: List<CloudDatabase>,
    picked: CloudDatabase?,
    wrong: Boolean,
    busy: String?,
    onPick: (CloudDatabase) -> Unit,
    onClose: () -> Unit,
    onOpen: (CloudDatabase, password: String, copy: Int) -> Unit,
) {
    AppDialog("Open from the cloud", onDismiss = onClose) {
        if (picked == null) {
            if (databases.isEmpty()) Words("There is no database in the cloud yet.")
            databases.forEach { database -> LinkRow(database.name, onClick = { onPick(database) }) }
            TextAction(PageAction("Cancel", run = onClose))
        } else {
            var password by remember(picked.name) { mutableStateOf("") }
            var copy by remember(picked.name) { mutableStateOf(0) }
            Words(picked.name)
            if (picked.copies.size > 1) {
                Words("Two devices uploaded it without seeing each other. Choose one.")
                Choices(
                    picked.copies.indices.toList(),
                    copy,
                    { copy = it },
                    { "Uploaded from ${picked.copies[it].device}" },
                    upright = true,
                )
            }
            Form(
                PageAction("Open", password.isNotEmpty() && busy == null) { onOpen(picked, password, copy) },
                onClose,
            ) {
                PasswordInput(password, { password = it }, "Password of the copy", error = "That password doesn't open it".takeIf { wrong })
            }
            busy?.let { Loading(what = it) }
        }
    }
}
