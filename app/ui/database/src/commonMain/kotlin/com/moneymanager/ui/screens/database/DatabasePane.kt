package com.moneymanager.ui.screens.database

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.moneymanager.compose.filepicker.SavedFile
import com.moneymanager.compose.filepicker.rememberFilesSaver
import com.moneymanager.credentialvault.CredentialVault
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.database.DatabasePages
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.status.CloudOffer
import com.moneymanager.presenter.status.Connected
import com.moneymanager.presenter.status.cloudLines
import com.moneymanager.remotestorage.sync.CloudAccount
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.Choices
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.Section
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import com.moneymanager.ui.screens.cloud.rememberCloudActing
import kotlinx.coroutines.launch

@Composable
internal fun PaneScope.DatabasePane(
    pages: DatabasePages,
    vault: CredentialVault,
    outside: DatabaseOutside,
) {
    // What doesn't change the database, such as tidying it, is seen by reading again.
    var again by remember { mutableStateOf(0) }
    var said by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // For a device without paths, where a copy is handed to its own dialog.
    val saver = rememberFilesSaver { saved -> said = "Saved a copy".takeIf { saved } }
    val result by read(pages, again) { pages.card() }
    val space by read(pages, again, open) { if (open) pages.space() else emptyList() }
    ReadContent(result) { card ->
        PageColumn {
            val where = if (outside.showsPaths) "${card.size}  ·  ${card.location}" else card.size
            PageHeading(card.name, facts = listOf(where, card.holds), back = back)
            CloudSection(pages, vault) { again++ }
            Section("The check") {
                Words(card.check)
                TextAction(
                    PageAction("Check again") {
                        scope.launch {
                            pages.check()
                            again++
                        }
                    },
                )
                if (card.problems > 0) TextAction(PageAction("See what it found") { goTo(Place.CHECKS) })
            }
            Folded("What takes up space", open, { open = it }, named = true) {
                ReadContent(space) { rows ->
                    rows?.forEach { row -> ListRow(row.label, after = row.size) }
                        ?: Remark("This device can't say what takes up space")
                }
            }
            TextAction(
                PageAction("Tidy up", writes = true) {
                    said = null
                    scope.launch {
                        said = pages.tidyUp()
                        again++
                    }
                },
            )
            TextAction(
                PageAction("Save a copy…") {
                    scope.launch {
                        val choose = outside.chooseNew
                        if (choose == null) {
                            saver.launch(listOf(SavedFile("${card.name} copy.db", pages.copy())))
                        } else {
                            val to = choose("${card.name} copy.db") ?: return@launch
                            said =
                                when (val done = pages.saveCopy(to)) {
                                    is SaveOutcome.Refused -> done.reason
                                    else -> "Saved a copy at $to"
                                }
                        }
                    }
                },
            )
            said?.let { Words(it) }
        }
    }
}

@Composable
private fun CloudSection(
    pages: DatabasePages,
    vault: CredentialVault,
    onChanged: () -> Unit,
) {
    val state by pages.cloud.status().collectAsState(null)
    val acting = rememberCloudActing(pages.cloud, vault)
    var keeping by remember { mutableStateOf(false) }
    var stopping by remember { mutableStateOf(false) }
    var compression by remember(pages.cloud) { mutableStateOf(pages.cloud.compressionLevel) }
    Section("Copy in the cloud") {
        val lines = state?.let(::cloudLines)
        if (lines == null) {
            Words(
                "A copy is compacted, compressed and encrypted with a password, and can be opened on another device.",
            )
            if (pages.account != null || pages.ownAccount != null) {
                TextAction(PageAction("Keep a copy in the cloud") { keeping = true })
            }
        } else {
            Words("Google Drive, as \"${lines.name}\"")
            Words(acting.busy?.let { "$it…" } ?: lines.lock ?: lines.word.orEmpty())
            acting.failed?.let { Problem(it) }
            val idle = acting.busy == null
            (lines.offer?.takeIf { it != CloudOffer.LOOK } ?: lines.button)?.let { offer ->
                TextAction(PageAction(if (offer == CloudOffer.UPLOAD) "Save now" else offer.label, idle) { acting.start(offer) })
            }
            TextAction(PageAction("Check", idle) { acting.start(CloudOffer.LOOK) })
            TextAction(PageAction("Stop", idle) { stopping = true })
        }
        Words("Upload compression")
        Remark("Applies to uploads from this device. 1 is fastest and 9 makes the smallest copy.")
        Choices(
            pages.cloud.compressionLevels.toList(),
            compression,
            onChoose = {
                pages.cloud.compressionLevel = it
                compression = it
            },
            label = { it.toString() },
        )
    }
    acting.Questions()
    if (keeping) {
        KeepDialog(pages, vault, onClose = { keeping = false }) {
            keeping = false
            onChanged()
        }
    }
    if (stopping) {
        AskDialog(
            "Stop keeping a copy?",
            listOf("The copy stays in the cloud, and this database stays as it is."),
            PageAction("Stop") {
                pages.cloud.stopKeeping()
                stopping = false
                onChanged()
            },
            PageAction("Cancel") { stopping = false },
        )
    }
}

@Composable
private fun KeepDialog(
    pages: DatabasePages,
    vault: CredentialVault,
    onClose: () -> Unit,
    onKept: () -> Unit,
) {
    var name by remember { mutableStateOf(pages.cloud.suggestedName()) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var own by remember { mutableStateOf(pages.account == null) }
    var clientId by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var taken by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val account: CloudAccount? =
        if (own) {
            pages.ownAccount?.takeIf { clientId.isNotBlank() && secret.isNotBlank() }?.invoke(clientId.trim(), secret.trim())
        } else {
            pages.account
        }
    val ready = busy == null && account != null && name.isNotBlank() && password.isNotEmpty() && password == again

    fun keep(replace: Boolean) {
        val to = account ?: return
        busy = "Uploading"
        failed = null
        taken = false
        scope.launch {
            val done = pages.cloud.keep(to, name, password, replace) { busy = it.detail }
            busy = null
            when (done) {
                Connected.Done -> onKept()
                Connected.NameTaken -> taken = true
                is Connected.Failed -> failed = done.says
            }
        }
    }

    CredentialsPrompt(vault)
    AppDialog("Keep a copy in the cloud", onDismiss = onClose) {
        Form(PageAction("Keep a copy", ready) { keep(replace = false) }, onClose) {
            TextInput(name, {
                name = it
                taken = false
            }, "Name")
            PasswordInput(password, { password = it }, "Password")
            PasswordInput(
                again,
                { again = it },
                "Password again",
                error = "They aren't the same".takeIf { again.isNotEmpty() && again != password },
            )
            Remark("A forgotten password can't be got back.")
            if (pages.ownAccount != null) {
                if (pages.account != null) {
                    TextAction(PageAction(if (own) "Use the app's Google client" else "Use your own Google client") { own = !own })
                }
                if (own) {
                    TextInput(clientId, { clientId = it }, "Client ID")
                    PasswordInput(secret, { secret = it }, "Client secret")
                }
            }
        }
        if (taken) {
            Problem("There is a copy called ${name.trim()} already")
            TextAction(PageAction("Replace it", ready) { keep(replace = true) })
        }
        failed?.let { Problem(it) }
        busy?.let { Loading(what = it) }
    }
}
