package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.jakewharton.mosaic.ui.Color
import com.moneymanager.credentialvault.VaultState
import com.moneymanager.files.expandTilde
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.database.DatabaseRow
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.status.Connected
import com.moneymanager.presenter.wizard.Opened
import com.moneymanager.presenter.wizard.WizardStep
import com.moneymanager.remotestorage.sync.CloudDatabase
import kotlinx.datetime.TimeZoneContext

internal class DatabaseState {
    var space by mutableStateOf(false)
    var said by mutableStateOf<String?>(null)
    var refreshes by mutableStateOf(0)
}

/** The wizard: a few of Set-up's pages, one after the other. */
internal data object WizardRef : PageRef

@Composable
internal fun DatabasePlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val pages = scope.pages
    val database = pages.databasePages
    val state = scope.session.databaseState
    val refreshes = state.refreshes
    val showSpace = state.space
    val read =
        read(pages.ledger, ref, refreshes, showSpace) {
            database.card() to if (showSpace) database.space() else null
        }
    val value = read.value
    val width = scope.width
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            val [card, space] = value
            buildList {
                add(Line(card.name))
                add(note("${card.size}  ·  ${card.location}"))
                add(Line(card.holds))
                add(Line(card.check, color = if (card.problems > 0) ALERT else Color.Unspecified))
                state.said?.let { add(Line(it)) }
                add(
                    Line("Check again", key = "check", open = {
                        scope.act {
                            database.check()
                            state.refreshes++
                        }
                    }),
                )
                if (card.problems > 0) add(Line("See what it found", key = "found", open = { scope.session.goTo(Place.CHECKS) }))
                add(tick("What takes the space", state.space, key = "space") { state.space = it })
                space?.forEach { add(Line(columns("  ${it.label}", it.size, width))) }
                offer(scope, "Tidy up") {
                    scope.act {
                        state.said = database.tidyUp()
                        state.refreshes++
                    }
                }
                add(
                    Line("Save a copy …", key = "copy", open = {
                        scope.ask(
                            "Where to write it",
                            scope.pages.ledger.location
                                .removeSuffix(".db") + "-copy.db",
                        ) { typed ->
                            scope.settle(database.saveCopy(expandTilde(typed))) { state.said = "Saved a copy" }
                        }
                    }),
                )
                if (scope.session.opened.cloud
                        .binding(pages.ledger.location) == null && database.account != null
                ) {
                    offer(scope, "Keep a copy in the cloud") { scope.keepCopy(state) }
                }
            }
        }
    Page(listOf(heading("The database")), lines, scope.session.cursor(ref), width, scope.height)
}

private fun PlaceScope.keepCopy(state: DatabaseState) =
    act {
        val cloud = pages.databasePages.cloud
        val account = pages.databasePages.account ?: return@act
        val name = prompter.text("Name of the copy", cloud.suggestedName()) ?: return@act
        val password = prompter.secret("Password to lock it with") ?: return@act
        if (prompter.secret("The password again") != password) {
            prompter.error("The two passwords differ")
            return@act
        }
        var done = cloud.keep(account, name, password)
        if (done is Connected.NameTaken && prompter.confirm("$name is there already. Write over it", default = false)) {
            done = cloud.keep(account, name, password, replace = true)
        }
        state.said =
            when (val kept = done) {
                Connected.Done -> "Kept a copy in the cloud"
                Connected.NameTaken -> "It wasn't kept"
                is Connected.Failed -> kept.says
            }
        state.refreshes++
    }

internal class DatabasesState {
    var refreshes by mutableStateOf(0)
    var cloud by mutableStateOf<List<CloudDatabase>?>(null)
}

@Composable
internal fun DatabasesPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val databases = scope.pages.databases
    val state = scope.session.databasesState
    val refreshes = state.refreshes
    val read = read(scope.pages.ledger, ref, refreshes) { databases.list() }
    val lines =
        buildList {
            read.value?.forEach { row ->
                add(
                    Line(columns("  ${row.name} · ${row.location}", row.says, scope.width), key = row.location, open = {
                        scope.openDatabase(row)
                    }),
                )
                if (!row.isOpen) {
                    if (row.missing && !row.onlyInCloud) {
                        add(
                            Line("      Find it …", key = "find ${row.location}", open = {
                                scope.ask("Where it is now") {
                                    scope.settle(databases.find(row, expandTilde(it)))
                                    state.refreshes++
                                }
                            }),
                        )
                    }
                    add(
                        Line("      Take off the list", key = "forget ${row.location}", open = {
                            scope.act {
                                scope.settle(databases.forget(row))
                                state.refreshes++
                            }
                        }),
                    )
                    if (!row.missing) {
                        add(Line("      Delete …", key = "delete ${row.location}", open = { scope.deleteDatabase(row, state) }))
                    }
                }
            } ?: addAll(waitingLines(read))
            add(heading(""))
            add(
                Line("New …", key = "new", open = {
                    scope.act {
                        val suggested = databases.suggested()
                        val typed = scope.prompter.text("Path of the new database", suggested) ?: return@act
                        scope.session.switchDatabase(expandTilde(typed))
                    }
                }),
            )
            add(
                Line("Open a file …", key = "open", open = {
                    scope.ask("Path of the database") { if (it.isNotBlank()) scope.session.switchDatabase(expandTilde(it)) }
                }),
            )
            add(
                Line("New, with sample data", key = "sample", open = {
                    scope.act { scope.opened(databases.createSample()) }
                }),
            )
            if (databases.hasCloud) {
                add(
                    Line("Open from the cloud …", key = "cloud", open = {
                        scope.act {
                            databases.browse().fold({ state.cloud = it }) { scope.prompter.error(it.message ?: "It couldn't be read") }
                        }
                    }),
                )
                state.cloud?.let { found ->
                    if (found.isEmpty()) add(note("There is no database in the cloud yet."))
                    found.forEach { cloud ->
                        add(Line("  ${cloud.name}", key = "cloud ${cloud.name}", open = { scope.openFromCloud(cloud) }))
                    }
                }
            }
        }
    Page(listOf(heading("Databases")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

/** What came of opening a database that the pages opened, which the terminal then takes up. */
private fun PlaceScope.opened(done: Opened) {
    when (done) {
        Opened.Done -> {
            session.opened.databases.current.value
                ?.let { session.switchDatabase(it.location) }
        }

        Opened.WrongPassword -> {
            prompter.error("The password doesn't open it")
        }

        is Opened.Failed -> {
            prompter.error(done.says)
        }
    }
}

private fun PlaceScope.openDatabase(row: DatabaseRow) {
    when {
        row.isOpen -> {
            prompter.warn("It is open")
        }

        row.onlyInCloud -> {
            act {
                val password = prompter.secret("Password of the copy in the cloud") ?: return@act
                opened(pages.databases.restore(row.location, password))
            }
        }

        row.missing -> {
            prompter.warn("The file isn't there: find it first")
        }

        else -> {
            session.switchDatabase(row.location)
        }
    }
}

private fun PlaceScope.deleteDatabase(
    row: DatabaseRow,
    state: DatabasesState,
) = act {
    val deletion = pages.databases.deletion(row)
    val typed = prompter.text("${deletion.says} Type ${row.name} to delete it", "") ?: return@act
    settle(pages.databases.delete(row, typed))
    state.refreshes++
}

private fun PlaceScope.openFromCloud(database: CloudDatabase) =
    act {
        val copies = database.copies

        fun open(copy: Int) =
            act {
                val password = prompter.secret("Password of ${database.name}") ?: return@act
                opened(pages.databases.openFromCloud(database, password, copy))
            }
        if (copies.size <= 1) {
            open(0)
        } else {
            pickOne("Which copy?", copies.indices.map { it to "Copy of ${copies[it].uploadedAt}" }, null) { open(it) }
        }
    }

@Composable
internal fun CredentialsPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val credentials = scope.pages.credentials
    val state by credentials.state.collectAsState()
    val card = credentials.card(state)
    val lines =
        buildList {
            add(Line(card.stands))
            card.file?.let { add(note(it)) }
            card.holds?.let { add(Line(it)) }
            card.connections.forEach { add(Line("  $it")) }

            fun work(
                label: String,
                key: String = label,
                run: suspend () -> Unit,
            ) = add(Line(label, key = key, open = { scope.act(run) }))
            when {
                card.unlocked -> work("Lock now") { scope.settle(credentials.lock()) }
                card.exists -> work("Unlock") { scope.settle(credentials.unlock()) }
                card.file != null -> work("Make one") { scope.settle(credentials.unlock()) }
            }
            if (card.exists) {
                work("Move it …") {
                    val to = scope.prompter.text("Where to", card.file.orEmpty()) ?: return@work
                    scope.settle(credentials.move(expandTilde(to)))
                }
                work("Use another …") {
                    val path = scope.prompter.text("Path of the file", "") ?: return@work
                    val password = scope.prompter.secret("Its password") ?: return@work
                    scope.settle(credentials.useAnother(expandTilde(path), password))
                }
            }
            if (card.unlocked) {
                work("Change the password …") {
                    val password = scope.prompter.secret("The new password") ?: return@work
                    if (scope.prompter.secret("The new password again") != password) {
                        scope.prompter.error("The two passwords differ")
                    } else {
                        scope.settle(credentials.changePassword(password))
                    }
                }
            }
        }
    Page(listOf(heading("Credentials")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun WizardPlace(scope: PlaceScope) {
    val wizard = scope.pages.wizard
    val connections = scope.pages.setupPages.connections
    val vault = connections?.vaultState?.collectAsState()?.value
    val read =
        read(scope.pages.ledger, WizardRef, vault) {
            // Before the steps are chosen: the connections that an open credentials file knows bring one with them.
            if (!scope.locked) {
                val _ = connections?.restore()
            }
            wizard.wizard(credentialsFile = vault is VaultState.Locked || vault is VaultState.Unlocked)
        }
    val value = read.value
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            buildList {
                value.steps.forEach { step ->
                    val done = if (step in value.done) "✓" else " "
                    add(Line("$done ${step.title} · ${step.why}", key = step, open = { scope.step(step) }))
                }
                add(heading(""))
                offer(scope, "Finish", "finish") { scope.finishSetup() }
                offer(scope, "Skip setup", "skip") { scope.finishSetup() }
            }
        }
    Page(listOf(heading("Set up Money Manager")), lines, scope.session.cursor(WizardRef), scope.width, scope.height)
}

private fun PlaceScope.finishSetup() =
    act {
        pages.wizard.finish()
        session.goTo(Place.FIRST)
    }

private fun PlaceScope.step(step: WizardStep) {
    when (step) {
        WizardStep.DATABASE -> {
            session.open(SetupRef(SetupPage.DATABASE))
        }

        WizardStep.STRATEGIES -> {
            session.open(SetupRef(SetupPage.CATALOGUE))
        }

        WizardStep.DEFAULTS -> {
            act {
                if (!locked) pages.wizard.fillIn(null, TimeZoneContext.System.currentTimeZone().id)
                session.open(SetupRef(SetupPage.DEFAULTS))
            }
        }

        WizardStep.FOLDERS -> {
            session.open(SetupRef(SetupPage.FOLDERS))
        }

        WizardStep.CONNECTIONS -> {
            session.open(SetupRef(SetupPage.CONNECTIONS))
        }

        WizardStep.CLOUD -> {
            if (locked) prompter.warn("Editing is locked") else keepCopy(session.databaseState)
        }
    }
}
