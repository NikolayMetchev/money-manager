package com.moneymanager.ui.screens.wizard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moneymanager.compose.filepicker.rememberFolderPicker
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.presenter.parts.PageAction
import com.moneymanager.presenter.setup.DefaultsPage
import com.moneymanager.presenter.status.Connected
import com.moneymanager.presenter.wizard.Wizard
import com.moneymanager.presenter.wizard.WizardFolder
import com.moneymanager.presenter.wizard.WizardPages
import com.moneymanager.presenter.wizard.WizardStep
import com.moneymanager.ui.components.AddDriveFolderAction
import com.moneymanager.ui.components.CredentialsPrompt
import com.moneymanager.ui.components.Empty
import com.moneymanager.ui.components.Loading
import com.moneymanager.ui.components.LocalWriteLock
import com.moneymanager.ui.components.PageColumn
import com.moneymanager.ui.components.PageHeading
import com.moneymanager.ui.components.PasswordInput
import com.moneymanager.ui.components.PrimaryButton
import com.moneymanager.ui.components.Problem
import com.moneymanager.ui.components.Rule
import com.moneymanager.ui.components.SystemBack
import com.moneymanager.ui.components.TextAction
import com.moneymanager.ui.components.TextInput
import com.moneymanager.ui.components.Theme
import com.moneymanager.ui.components.Words
import com.moneymanager.ui.components.rememberAsking
import com.moneymanager.ui.screens.settings.CatalogueContent
import com.moneymanager.ui.screens.settings.ConnectionsContent
import com.moneymanager.ui.screens.settings.DefaultsFields
import com.moneymanager.ui.screens.settings.SharingContent
import kotlinx.coroutines.launch

/**
 * The wizard (docs/v2/design/ui/wizard.md, "The wizard"): a few of Set-up's pages one after the other, with a sentence
 * about why each matters. Any step can be skipped, and so can all that are left. [onDone] hears that it is over.
 */
@Composable
fun WizardScreen(
    pages: WizardPages,
    content: WizardContent,
    onDone: () -> Unit,
) {
    var revision by remember { mutableStateOf(0) }
    var at by remember { mutableStateOf(1) }
    val scope = rememberCoroutineScope()
    val locked = LocalWriteLock.current != null
    val vault by content.vault.state.collectAsState()
    val wizard by produceState<Wizard?>(null, revision, vault) {
        // Before the steps are chosen: the connections that an open credentials file knows bring one with them.
        if (!locked) {
            val _ = content.connections?.restore()
        }
        value = pages.wizard(credentialsFile = vault is VaultState.Locked || vault is VaultState.Unlocked)
    }

    fun finish() {
        scope.launch {
            // A database that was locked while the wizard ran can still be left for. It comes again next time.
            if (!locked) pages.finish()
            onDone()
        }
    }

    val shown = wizard
    if (shown == null) {
        Loading(what = "Reading the database")
        return
    }
    val steps =
        shown.steps
            .filter { it != WizardStep.FOLDERS || content.folders || content.sources.folders.drive }
            .filter { it != WizardStep.CONNECTIONS || content.connections != null }
    val index = at.coerceIn(0, steps.lastIndex)
    val step = steps[index]
    val last = index == steps.lastIndex

    fun move(by: Int) {
        revision++
        at = index + by
    }

    SystemBack(enabled = index > 0) { move(-1) }

    Column(Modifier.fillMaxSize()) {
        PageColumn(Modifier.weight(1f).fillMaxWidth()) {
            PageHeading("Set up Money Manager", actions = listOf(PageAction("Skip setup") { finish() }))
            Steps(steps, shown, step)
            Rule()
            Words(step.title, style = Theme.type.heading)
            Words(step.why)
            when (step) {
                WizardStep.DATABASE -> {
                    Words("It is made, and it is open. Nothing else to do here.")
                }

                WizardStep.STRATEGIES -> {
                    content.sharing?.let { SharingContent(it, content.connections?.vault) { revision++ } }
                    CatalogueContent(content.catalogue)
                }

                WizardStep.DEFAULTS -> {
                    DefaultsStep(pages, content) { move(-1) }
                }

                WizardStep.FOLDERS -> {
                    FoldersStep(pages, content)
                }

                WizardStep.CONNECTIONS -> {
                    content.connections?.let { ConnectionsContent(it, revision, chosen = null, onOpen = null) }
                }

                WizardStep.CLOUD -> {
                    CloudStep(pages) { revision++ }
                }
            }
        }
        Rule()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
            Arrangement.spacedBy(14.dp),
            Alignment.CenterVertically,
        ) {
            if (index > 0) TextAction(PageAction("Back") { move(-1) })
            Column(Modifier.weight(1f)) {}
            if (!last && step != WizardStep.DATABASE) TextAction(PageAction("Skip") { move(1) })
            PrimaryButton(PageAction(if (last) "Finish" else "Next") { if (last) finish() else move(1) })
        }
    }
}

@Composable
private fun Steps(
    steps: List<WizardStep>,
    wizard: Wizard,
    step: WizardStep,
) {
    if (Theme.smallScreen) {
        Words("Step ${steps.indexOf(step) + 1} of ${steps.size}: ${step.title}", style = Theme.type.small)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        steps.forEach { one ->
            val mark =
                when (one) {
                    step -> "●"
                    in wizard.done -> "✓"
                    else -> "○"
                }
            Words(
                "$mark ${one.title}",
                style = Theme.type.small,
                color = if (one == step) Theme.colours.ink else Theme.colours.quiet,
            )
        }
    }
}

@Composable
private fun DefaultsStep(
    pages: WizardPages,
    content: WizardContent,
    back: () -> Unit,
) {
    var revision by remember { mutableStateOf(0) }
    val asking = rememberAsking("wizard defaults")
    val page by produceState<DefaultsPage?>(null, revision) {
        pages.fillIn(content.currency, content.timeZone)
        value = content.places.defaults()
    }
    val shown = page ?: return Loading(what = "Reading the database")
    if (shown.currencies.isEmpty()) {
        Empty("There are no currencies yet. Add them in the step before.")
        TextAction(PageAction("Back to strategies", run = back))
        return
    }
    DefaultsFields(content.places, shown, asking) { revision++ }
}

@Composable
private fun FoldersStep(
    pages: WizardPages,
    content: WizardContent,
) {
    var revision by remember { mutableStateOf(0) }
    val folders by produceState<List<WizardFolder>?>(null, revision) { value = pages.folders() }
    val scope = rememberCoroutineScope()
    val sources = content.sources
    val folder =
        rememberFolderPicker { picked ->
            if (picked != null) {
                scope.launch {
                    sources.folders.addLocal(picked.ref, picked.displayName)
                    revision++
                }
            }
        }
    folders?.forEach { Words(it.path) }
    if (folders?.isEmpty() == true) Empty("No folder has been chosen. Files can also be added one at a time.")
    if (content.folders) TextAction(PageAction("Add a folder…", writes = true) { folder.launch() })
    AddDriveFolderAction(sources.folders) { revision++ }
    if (sources.folders.drive) CredentialsPrompt(content.vault)
}

@Composable
private fun CloudStep(
    pages: WizardPages,
    connected: () -> Unit,
) {
    var name by remember { mutableStateOf(pages.suggestedName()) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var taken by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(name) { taken = false }

    fun keep(replace: Boolean) {
        busy = "Signing in and uploading"
        failed = null
        scope.launch {
            when (val done = pages.connect(name, password, replace) { busy = it.detail }) {
                Connected.Done -> connected()
                Connected.NameTaken -> taken = true
                is Connected.Failed -> failed = done.says
            }
            busy = null
        }
    }

    val matching = password.isNotEmpty() && password == again
    TextInput(name, { name = it }, "Name")
    PasswordInput(password, { password = it }, "Password")
    PasswordInput(
        again,
        { again = it },
        "Password again",
        error = "They aren't the same".takeIf { again.isNotEmpty() && again != password },
    )
    Words("A forgotten password can't be got back.", style = Theme.type.small, color = Theme.colours.quiet)
    failed?.let { Problem(it) }
    if (taken) {
        Problem("There is a database called $name already. Use another name, or write over it, which sets it aside here.")
        TextAction(PageAction("Write over it", matching && busy == null) { keep(true) })
    }
    busy?.let { Loading(what = it) }
    PrimaryButton(PageAction("Keep a copy", matching && name.isNotBlank() && busy == null) { keep(false) })
}
