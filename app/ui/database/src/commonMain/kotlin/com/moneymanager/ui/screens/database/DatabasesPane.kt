package com.moneymanager.ui.screens.database

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.moneymanager.coroutines.runCatchingCancellable
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.database.DatabaseRow
import com.moneymanager.presenter.database.DatabasesPages
import com.moneymanager.presenter.database.Deletion
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.status.CloudDone
import com.moneymanager.presenter.status.CloudPages
import com.moneymanager.presenter.wizard.Opened
import com.moneymanager.remotestorage.sync.CloudDatabase
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

/** What the dialogs of the list are about. */
private sealed interface Asked {
    data class Leave(
        val open: suspend () -> Opened,
    ) : Asked

    data class Name(
        val suggested: String,
    ) : Asked

    /** The password of the copy that a database is only in. */
    data class Restore(
        val row: DatabaseRow,
    ) : Asked

    data class Delete(
        val deletion: Deletion,
    ) : Asked

    data class Cloud(
        val databases: List<CloudDatabase>,
    ) : Asked
}

@Composable
internal fun PaneScope.DatabasesPane(
    pages: DatabasesPages,
    cloud: CloudPages,
    vault: CredentialVault,
    outside: DatabaseOutside,
) {
    var again by remember { mutableStateOf(0) }
    var asked by remember { mutableStateOf<Asked?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var wrong by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val result by read(pages, again) { pages.list() }

    fun work(
        what: String,
        run: suspend () -> Unit,
    ) {
        busy = what
        failed = null
        scope.launch {
            // A file that was chosen may not be a database of this app.
            runCatchingCancellable { run() }.onFailure { failed = it.message ?: "It couldn't be done" }
            busy = null
            again++
        }
    }

    fun opened(done: Opened) {
        when (done) {
            Opened.Done -> asked = null
            Opened.WrongPassword -> wrong = true
            is Opened.Failed -> failed = done.says
        }
    }

    fun said(done: SaveOutcome<Preview>) {
        if (done is SaveOutcome.Refused) failed = done.reason
    }

    // Choosing one asks first what to do with changes that the cloud hasn't, as closing does.
    fun leave(open: suspend () -> Opened) {
        work("Opening") {
            if (pages.leavesChanges()) asked = Asked.Leave(open) else opened(open())
        }
    }

    fun find(row: DatabaseRow) {
        val choose = outside.chooseFile ?: return
        work("Finding") { choose()?.let { said(pages.find(row, it)) } }
    }

    fun new() {
        work("Making the database") {
            val suggested = pages.suggested()
            val choose = outside.chooseNew
            if (choose == null) {
                asked = Asked.Name(suggested)
            } else {
                choose(suggested.substringAfterLast('/').substringAfterLast('\\'))?.let { leave { pages.create(it) } }
            }
        }
    }

    CredentialsPrompt(vault)
    ReadContent(result) { rows ->
        PageColumn {
            PageHeading("Databases", back = back)
            busy?.let { Loading(what = it) }
            failed?.let { Problem(it) }
            val idle = busy == null
            rows.forEach { row ->
                ListRow(
                    row.name,
                    about = if (outside.showsPaths) row.location else "",
                    note = row.says,
                    chosen = row.isOpen,
                    onClick =
                        when {
                            row.isOpen || row.missing || !idle -> null
                            row.onlyInCloud -> ({ asked = Asked.Restore(row) })
                            else -> ({ leave { pages.switchTo(row.location) } })
                        },
                )
                if (!row.isOpen) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (row.missing && outside.chooseFile != null) {
                            TextAction(PageAction("Find it…", idle) { find(row) })
                        }
                        TextAction(PageAction("Take off the list", idle) { work("Working") { said(pages.forget(row)) } })
                        if (!row.missing && !row.onlyInCloud) {
                            TextAction(
                                PageAction("Delete…", idle) { work("Working") { asked = Asked.Delete(pages.deletion(row)) } },
                            )
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TextAction(PageAction("New…", idle) { new() })
                outside.chooseFile?.let { choose ->
                    TextAction(PageAction("Open a file…", idle) { work("Opening") { choose()?.let { leave { pages.switchTo(it) } } } })
                }
                if (pages.hasCloud) {
                    TextAction(
                        PageAction("Open from the cloud…", idle) {
                            work("Looking in the cloud") {
                                pages
                                    .browse()
                                    .onSuccess { asked = Asked.Cloud(it) }
                                    .onFailure { failed = it.message ?: "It couldn't be read" }
                            }
                        },
                    )
                }
                TextAction(
                    PageAction("New, with sample data", idle) {
                        leave { pages.createSample { busy = it.detail } }
                    },
                )
            }
        }
    }

    when (val dialog = asked) {
        null -> {}

        is Asked.Leave -> {
            LeaveDialog(cloud, onClose = { asked = null }) {
                asked = null
                work("Opening") { opened(dialog.open()) }
            }
        }

        is Asked.Name -> {
            var name by remember { mutableStateOf(dialog.suggested.substringAfterLast('/').removeSuffix(".db")) }
            AppDialog("New database", onDismiss = { asked = null }) {
                Form(
                    PageAction("Make it", name.isNotBlank()) {
                        asked = null
                        leave { pages.create(dialog.suggested.substringBeforeLast('/', "") + "/" + name.trim() + ".db") }
                    },
                    { asked = null },
                ) {
                    TextInput(name, { name = it }, "Name")
                }
            }
        }

        is Asked.Restore -> {
            var password by remember(dialog.row.location) { mutableStateOf("") }
            AppDialog("Take  from the cloud", onDismiss = {
                asked = null
                wrong = false
            }) {
                Form(
                    PageAction("Open", password.isNotEmpty() && busy == null) {
                        wrong = false
                        leave { pages.restore(dialog.row.location, password) { busy = it.detail } }
                    },
                    {
                        asked = null
                        wrong = false
                    },
                ) {
                    PasswordInput(
                        password,
                        { password = it },
                        "Password of the copy",
                        error = "That password doesn't open it".takeIf { wrong },
                    )
                }
                busy?.let { Loading(what = it) }
            }
        }

        is Asked.Delete -> {
            DeleteDialog(dialog.deletion, onClose = { asked = null }) { typed ->
                asked = null
                work("Deleting") { said(pages.delete(dialog.deletion.row, typed)) }
            }
        }

        is Asked.Cloud -> {
            CloudDialog(dialog.databases, wrong, busy, onClose = {
                asked = null
                wrong = false
            }) { database, password, copy ->
                wrong = false
                leave { pages.openFromCloud(database, password, copy) { busy = it.detail } }
            }
        }
    }
}

/** What to do with changes that the cloud hasn't, before another database is opened. */
@Composable
private fun LeaveDialog(
    cloud: CloudPages,
    onClose: () -> Unit,
    onLeave: () -> Unit,
) {
    var upload by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val asks = upload && cloud.needsPassword()
    AppDialog("Open another database", onDismiss = onClose) {
        Words("There are changes here that the cloud hasn't.")
        Form(
            PageAction("Open", !busy && (!asks || password.isNotEmpty())) {
                if (!upload) {
                    onLeave()
                } else {
                    busy = true
                    failed = null
                    scope.launch {
                        val done = cloud.upload(password.ifEmpty { null })
                        busy = false
                        when (done) {
                            CloudDone.Done -> onLeave()
                            CloudDone.WrongPassword -> failed = "That password doesn't open it"
                            CloudDone.Choose -> failed = "The cloud has changed too. Choose which to keep first"
                            is CloudDone.Failed -> failed = done.says
                        }
                    }
                }
            },
            onClose,
        ) {
            Choices(
                listOf(true, false),
                upload,
                { upload = it },
                { if (it) "Upload, then open it" else "Open it, and upload later" },
                upright = true,
            )
            if (asks) PasswordInput(password, { password = it }, "Password of the copy")
        }
        failed?.let { Problem(it) }
        if (busy) Loading(what = "Uploading")
    }
}

@Composable
private fun DeleteDialog(
    deletion: Deletion,
    onClose: () -> Unit,
    onDelete: (typed: String) -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    AppDialog("Delete ${deletion.row.name}?", onDismiss = onClose) {
        Words(deletion.says)
        Remark("Type its name to delete it.")
        Form(PageAction("Delete", typed.trim() == deletion.row.name) { onDelete(typed) }, onClose) {
            TextInput(typed, { typed = it }, "Name")
        }
    }
}

@Composable
private fun CloudDialog(
    databases: List<CloudDatabase>,
    wrong: Boolean,
    busy: String?,
    onClose: () -> Unit,
    onOpen: (CloudDatabase, password: String, copy: Int) -> Unit,
) {
    var picked by remember { mutableStateOf<CloudDatabase?>(null) }
    AppDialog("Open from the cloud", onDismiss = onClose) {
        val database = picked
        if (database == null) {
            if (databases.isEmpty()) Words("There is no database in the cloud yet.")
            databases.forEach { LinkRow(it.name, onClick = { picked = it }) }
            TextAction(PageAction("Cancel", run = onClose))
        } else {
            var password by remember(database.name) { mutableStateOf("") }
            var copy by remember(database.name) { mutableStateOf(0) }
            Words(database.name)
            if (database.copies.size > 1) {
                Words("Two devices uploaded it without seeing each other. Choose one.")
                Choices(
                    database.copies.indices.toList(),
                    copy,
                    { copy = it },
                    { "Uploaded from ${database.copies[it].device}" },
                    upright = true,
                )
            }
            Form(PageAction("Open", password.isNotEmpty() && busy == null) { onOpen(database, password, copy) }, onClose) {
                PasswordInput(
                    password,
                    { password = it },
                    "Password of the copy",
                    error = "That password doesn't open it".takeIf { wrong },
                )
            }
            busy?.let { Loading(what = it) }
        }
    }
}
