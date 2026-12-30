package com.moneymanager.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import com.moneymanager.compose.filepicker.FilePickerResult
import com.moneymanager.compose.filepicker.rememberFilePicker
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.parts.Standing
import com.moneymanager.presenter.setup.ConnectionPages
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.presenter.setup.ConnectionRow
import com.moneymanager.presenter.setup.ProviderChoice
import com.moneymanager.ui.components.AppDialog
import com.moneymanager.ui.components.Asking
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.DownloadNotice
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Form
import com.moneymanager.ui.components.LinkRow
import com.moneymanager.ui.components.ListRow
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.Remark
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.foundation.PaneScope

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
    val update by rememberUpdatedState { secret: String, value: String -> onChange(secrets + (secret to value)) }
    provider.secrets.forEach { secret ->
        SecretField(secret, secrets[secret].orEmpty()) { update(secret, it) }
    }
}

@Composable
internal fun SecretField(
    name: String,
    value: String,
    rememberPicker: @Composable ((FilePickerResult?) -> Unit) -> (() -> Unit) = { rememberSecretPicker(it) },
    onChange: (String) -> Unit,
) {
    var loadedFrom by remember { mutableStateOf<String?>(null) }
    val pickFile =
        rememberPicker { picked ->
            if (picked != null) {
                onChange(picked.content)
                loadedFrom = picked.fileName
            }
        }
    PasswordInput(
        value,
        {
            loadedFrom = null
            onChange(it)
        },
        name,
        hint = loadedFrom?.let { "Loaded from $it" }.orEmpty(),
    )
    TextAction(PageAction("From a file…", writes = true, run = pickFile))
}

@Composable
private fun rememberSecretPicker(onPicked: (FilePickerResult?) -> Unit): () -> Unit =
    rememberFilePicker(listOf("application/x-pem-file", "application/json", "text/plain", "*/*"), onPicked)::launch

/** Types the secrets of a connection again. */
@Composable
internal fun SecretsDialog(
    provider: ProviderChoice,
    asking: Asking,
    onClose: () -> Unit,
    onSave: suspend (Map<String, String>) -> SaveOutcome<Preview>,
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
