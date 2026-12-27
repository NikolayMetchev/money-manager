package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.moneymanager.presenter.imports.ReportRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.setup.ConnectionPages
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.ui.components.AskDialog
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.DownloadNotice
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Folded
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TickBox
import com.moneymanager.ui.components.Verdict
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope
import com.moneymanager.ui.foundation.ReadContent
import kotlinx.coroutines.launch

private enum class ConnectionDialog { SECRETS, RENAME, REMOVE, KEY }

/** One login: how its last download went, its downloads, and its secrets, name and removal. */
@Composable
internal fun PaneScope.ConnectionPane(
    pages: ConnectionPages,
    outside: SetupOutside?,
    ref: ConnectionRef,
) {
    var changed by rememberSaveable(ref.connection) { mutableStateOf(0) }
    val result by read(pages, ref, changed) { pages.page(ref.connection) }
    val asking = rememberAsking(ref)
    var dialog by remember(ref) { mutableStateOf<ConnectionDialog?>(null) }
    var downloads by rememberSaveable(ref.connection) { mutableStateOf(false) }
    var copied by remember(ref) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    CredentialsPrompt(pages.vault)
    ReadContent(result) { page ->
        if (page == null) {
            Empty("There is no such connection any more")
            return@ReadContent
        }
        val id = page.id
        PageColumn {
            PageHeading(page.name, facts = listOf(page.provider.strategy), back = back)
            DownloadNotice()
            page.problem?.let { why ->
                Verdict(
                    Standing.DIFFERS,
                    "The last download failed: \"$why\"",
                    actions = listOf(PageAction("Type the secrets again", writes = true) { dialog = ConnectionDialog.SECRETS }),
                )
            }
            if (outside != null) {
                LinkRow(
                    "Download now",
                    onClick = {
                        outside.download(page.name)
                        open(ReportRef)
                    },
                    writes = true,
                )
            }
            if (page.downloads.isEmpty()) {
                Remark("Nothing has been downloaded yet")
            } else {
                Folded(
                    if (page.downloads.size == 1) "1 download" else "${page.downloads.size} downloads",
                    downloads,
                    { downloads = it },
                    named = true,
                ) {
                    page.downloads.forEach { line ->
                        LinkRow(line.says, onClick = { open(SourceRef(line.source)) }, says = line.problem.orEmpty())
                    }
                }
            }
            TickBox("Add without asking", page.unasked, { ticked ->
                asking.ask(onSaved = { changed++ }) { pages.setUnasked(id, ticked) }
            }, writes = true)
            if (page.provider.signs) {
                TextAction(PageAction("Make a new key for signing", writes = true) { dialog = ConnectionDialog.KEY })
                TextAction(
                    PageAction("Copy the public half of the key") {
                        scope.launch {
                            val key = pages.publicKey(id)
                            if (key != null) outside?.copy?.invoke(key)
                            copied = if (key == null) "No key has been made" else "Copied"
                        }
                    },
                )
                copied?.let { Remark(it) }
            }
            if (page.provider.secrets.isNotEmpty()) {
                TextAction(PageAction("Replace the secrets", writes = true) { dialog = ConnectionDialog.SECRETS })
            }
            TextAction(PageAction("Rename", writes = true) { dialog = ConnectionDialog.RENAME })
            TextAction(PageAction("Remove", writes = true) { dialog = ConnectionDialog.REMOVE })
        }
        val close = { dialog = null }
        when (dialog) {
            ConnectionDialog.SECRETS -> {
                SecretsDialog(page.provider, asking, close) { pages.replaceSecrets(id, it) }
            }

            ConnectionDialog.RENAME -> {
                TextDialog("Rename", "Name", "Rename", close, page.name) { name ->
                    asking.ask(onSaved = { changed++ }) { pages.rename(id, name) }
                }
            }

            ConnectionDialog.REMOVE -> {
                AskDialog(
                    "Remove ${page.name}?",
                    listOf("Its secrets are forgotten. What it downloaded stays, and says which connection it came from."),
                    PageAction("Remove", writes = true) {
                        dialog = null
                        asking.ask(onSaved = ::close) { pages.remove(id) }
                    },
                    PageAction("Cancel", run = close),
                )
            }

            ConnectionDialog.KEY -> {
                AskDialog(
                    "Make a new key?",
                    listOf("The key that the provider knows stops working. It has to be given the new public half."),
                    PageAction("Make a new key", writes = true) {
                        dialog = null
                        asking.ask { pages.makeKey(id) }
                    },
                    PageAction("Cancel", run = close),
                )
            }

            null -> {}
        }
    }
}
