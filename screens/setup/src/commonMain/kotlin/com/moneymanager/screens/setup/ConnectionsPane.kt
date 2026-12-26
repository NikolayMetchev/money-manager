package com.moneymanager.screens.setup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.pages.parts.Outcome
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.parts.Standing
import com.moneymanager.pages.setup.ConnectionPages
import com.moneymanager.pages.setup.ConnectionRef
import com.moneymanager.pages.setup.ConnectionRow
import com.moneymanager.pages.setup.ProviderChoice
import com.moneymanager.screens.frame.PaneScope
import com.moneymanager.screens.parts.AppDialog
import com.moneymanager.screens.parts.Asking
import com.moneymanager.screens.parts.CredentialsPrompt
import com.moneymanager.screens.parts.DownloadNotice
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Form
import com.moneymanager.screens.parts.LinkRow
import com.moneymanager.screens.parts.ListRow
import com.moneymanager.screens.parts.Loading
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PasswordInput
import com.moneymanager.screens.parts.Remark
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.rememberAsking

/**
 * The connections, and adding one. It is Set-up's and the wizard's, so it draws no heading. [onOpen] is null where a
 * connection has no page to open. [revision] changes when something else was saved.
 */
@Composable
fun ConnectionsContent(
    pages: ConnectionPages,
    revision: Any?,
    chosen: Long?,
    onOpen: ((Long) -> Unit)?,
) {
    val vault by pages.vaultState.collectAsState()
    var changed by remember { mutableStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    val asking = rememberAsking("connections")
    // Once the file is open, the connections that only it knows are made again.
    val rows by produceState<List<ConnectionRow>?>(null, revision, changed, vault) {
        val _ = pages.restore()
        value = pages.list()
    }
    CredentialsPrompt(pages.vault)
    val shown = rows ?: return Loading(what = "Reading the database")
    DownloadNotice()
    if (shown.isEmpty()) Empty("There are no connections yet")
    shown.forEach { row ->
        ListRow(
            row.name,
            about = listOf(row.strategy, row.problem ?: row.says).joinToString("  ·  "),
            standing = Standing.DIFFERS.takeIf { row.problem != null },
            chosen = chosen == row.id,
            onClick = onOpen?.let { open -> { open(row.id) } },
        )
    }
    TextAction(PageAction("Add a connection", writes = true) { adding = true })
    if (vault is VaultState.Locked) {
        TextAction(PageAction("Find my connections in the credentials file", writes = true) { asking.ask { pages.unlock() } })
    }
    if (adding) {
        AddConnectionDialog(pages, { adding = false }) { name, strategy, secrets ->
            asking.ask(onSaved = { changed++ }) { pages.add(name, strategy, secrets) }
        }
    }
}

/** Two steps: which bank or exchange, then what its strategy says, a name and each secret in its own field. */
@Composable
private fun AddConnectionDialog(
    pages: ConnectionPages,
    onClose: () -> Unit,
    onAdd: (name: String, strategy: String, secrets: Map<String, String>) -> Unit,
) {
    val providers by produceState<List<ProviderChoice>?>(null) { value = pages.providers() }
    var chosen by remember { mutableStateOf<ProviderChoice?>(null) }
    val provider = chosen
    if (provider == null) {
        AppDialog("Which bank or exchange?", onDismiss = onClose) {
            val offered = providers
            if (offered == null) Loading()
            if (offered?.isEmpty() == true) Empty("No strategy downloads. Add one from the catalogue.")
            offered?.forEach { LinkRow(it.strategy, onClick = { chosen = it }) }
        }
        return
    }
    var name by remember { mutableStateOf(provider.strategy) }
    val secrets = remember(provider) { mutableStateOf(emptyMap<String, String>()) }
    val taken by produceState(false, name) { value = pages.taken(name) }
    val typed = provider.secrets.all { !secrets.value[it].isNullOrBlank() }
    AppDialog("Connect to ${provider.strategy}", onDismiss = onClose) {
        Form(
            PageAction("Add", name.isNotBlank() && !taken && typed, writes = true) {
                onClose()
                onAdd(name, provider.strategy, secrets.value)
            },
            onClose,
        ) {
            Instructions(provider)
            TextInput(
                name,
                { name = it },
                "Name of the connection",
                error = "There is one of this name already".takeIf { taken },
            )
            SecretFields(provider, secrets.value) { secrets.value = it }
        }
    }
}

@Composable
private fun Instructions(provider: ProviderChoice) {
    val links = LocalUriHandler.current
    provider.steps.forEachIndexed { index, step -> Remark("${index + 1}. $step") }
    provider.page?.let { page -> TextAction(PageAction("Open the page where the key is made") { links.openUri(page) }) }
    if (provider.signs) Remark("A key for signing is made here. Give the provider its public half, from the connection's page.")
}

@Composable
private fun SecretFields(
    provider: ProviderChoice,
    secrets: Map<String, String>,
    onChange: (Map<String, String>) -> Unit,
) {
    provider.secrets.forEach { secret ->
        PasswordInput(secrets[secret].orEmpty(), { onChange(secrets + (secret to it)) }, secret)
    }
}

/** Types the secrets of a connection again. */
@Composable
internal fun SecretsDialog(
    provider: ProviderChoice,
    asking: Asking,
    onClose: () -> Unit,
    onSave: suspend (Map<String, String>) -> Outcome,
) {
    var secrets by remember { mutableStateOf(emptyMap<String, String>()) }
    AppDialog("Type the secrets again", onDismiss = onClose) {
        Form(
            PageAction("Save", provider.secrets.all { !secrets[it].isNullOrBlank() }, writes = true) {
                onClose()
                asking.ask { onSave(secrets) }
            },
            onClose,
        ) {
            Instructions(provider)
            SecretFields(provider, secrets) { secrets = it }
        }
    }
}

@Composable
internal fun PaneScope.ConnectionsPane(pages: ConnectionPages) {
    var changed by rememberSaveable { mutableStateOf(0) }
    val result by read(pages) { changed++ }
    PageColumn {
        PageHeading("Connections", back = back)
        ConnectionsContent(pages, result, (this@ConnectionsPane.chosen as? ConnectionRef)?.connection) { open(ConnectionRef(it)) }
    }
}
