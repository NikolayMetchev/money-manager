package com.moneymanager.screens.wizard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.moneymanager.pages.cloud.Connected
import com.moneymanager.pages.parts.PageAction
import com.moneymanager.pages.setup.DefaultsPage
import com.moneymanager.pages.sources.SourcePages
import com.moneymanager.pages.wizard.Wizard
import com.moneymanager.pages.wizard.WizardFolder
import com.moneymanager.pages.wizard.WizardPages
import com.moneymanager.pages.wizard.WizardStep
import com.moneymanager.screens.parts.Empty
import com.moneymanager.screens.parts.Loading
import com.moneymanager.screens.parts.LocalWriteLock
import com.moneymanager.screens.parts.PageColumn
import com.moneymanager.screens.parts.PageHeading
import com.moneymanager.screens.parts.PasswordInput
import com.moneymanager.screens.parts.PrimaryButton
import com.moneymanager.screens.parts.Problem
import com.moneymanager.screens.parts.Rule
import com.moneymanager.screens.parts.SystemBack
import com.moneymanager.screens.parts.TextAction
import com.moneymanager.screens.parts.TextInput
import com.moneymanager.screens.parts.Theme
import com.moneymanager.screens.parts.Words
import com.moneymanager.screens.parts.rememberAsking
import com.moneymanager.screens.setup.CatalogueContent
import com.moneymanager.screens.setup.ConnectionsContent
import com.moneymanager.screens.setup.DefaultsFields
import com.moneymanager.screens.setup.SharingContent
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
    val wizard by produceState<Wizard?>(null, revision) { value = pages.wizard() }
    val scope = rememberCoroutineScope()

    val locked = LocalWriteLock.current != null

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
            .filter { it != WizardStep.FOLDERS || content.folders }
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
                    FoldersStep(pages, content.sources)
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
    sources: SourcePages,
) {
    var revision by remember { mutableStateOf(0) }
    val folders by produceState<List<WizardFolder>?>(null, revision) { value = pages.folders() }
    val scope = rememberCoroutineScope()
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
    TextAction(PageAction("Add a folder…", writes = true) { folder.launch() })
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
