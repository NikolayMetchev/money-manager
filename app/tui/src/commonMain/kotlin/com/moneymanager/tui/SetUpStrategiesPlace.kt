package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.CatalogueKind
import com.moneymanager.files.expandTilde
import com.moneymanager.files.isRegularFile
import com.moneymanager.files.readText
import com.moneymanager.files.writeText
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.imports.FolderRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.setup.CatalogueLine
import com.moneymanager.presenter.setup.ConnectionRef
import com.moneymanager.presenter.setup.ProviderChoice
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.strategycatalog.CatalogueState
import com.moneymanager.strategycatalog.DifferingPart
import com.moneymanager.strategycatalog.KeepSide
import kotlinx.io.files.Path

private fun MutableList<Line>.partLines(parts: List<DifferingPart>) =
    parts.forEach { add(note("    ${it.path}: ${it.here.ifEmpty { "nothing" }} here, ${it.there.ifEmpty { "nothing" }} there")) }

@Composable
internal fun StrategiesPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val setup = scope.pages.setupPages
    val state = scope.session.setupState.search(ref)
    val catalogueState = scope.session.catalogueState
    val refreshes = catalogueState.refreshes
    val read = read(scope.pages.ledger, ref, refreshes) { setup.strategies.list() to setup.sharing?.page() }
    val value = read.value
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            val [strategies, sharing] = value
            buildList {
                add(scope.searchLine(state))
                add(Line("The catalogue", key = "catalogue", open = { scope.session.open(SetupRef(SetupPage.CATALOGUE)) }))
                offer(scope, "Add one from a file") {
                    scope.ask("Path of the strategy") { typed -> scope.addStrategy(typed) }
                }
                strategies.filter { it.matches(state.query) }.forEach { strategy ->
                    val notes = listOfNotNull("in use".takeIf { strategy.inUse }, "newer in the catalogue".takeIf { strategy.update })
                    val word = strategy.problem ?: notes.joinToString(", ")
                    add(
                        Line(columns("  ${strategy.name} · ${strategy.says}", word, scope.width), key = strategy.name, open = {
                            scope.session.open(StrategyPageRef(strategy.name))
                        }),
                    )
                }
                if (sharing != null && setup.sharing?.available == true) {
                    add(heading("Shared with your other devices"))
                    add(note(if (sharing.on) "On, through ${sharing.through}" else "Off"))
                    sharing.problem?.let { add(Line(it, color = ALERT)) }
                    catalogueState.shared?.let { add(Line(it)) }
                    val shared = checkNotNull(setup.sharing)

                    fun then(work: suspend () -> String) =
                        scope.act {
                            catalogueState.shared = work()
                            catalogueState.refreshes++
                        }
                    if (sharing.on) {
                        offer(scope, "Sync now") { then { shared.sync().says } }
                        offer(scope, "Sign in again") { then { shared.signIn().says } }
                        offer(scope, "Stop sharing") { shared.turnOff().also { catalogueState.refreshes++ } }
                        sharing.differing.forEach { item ->
                            add(Line("  ${item.name} · ${item.says}", color = ALERT))
                            partLines(item.parts)
                            offer(scope, "Keep the one here", "here ${item.name}") {
                                then { shared.sync(mapOf(item.name to KeepSide.HERE)).says }
                            }
                            offer(scope, "Keep the shared one", "there ${item.name}") {
                                then { shared.sync(mapOf(item.name to KeepSide.THERE)).says }
                            }
                        }
                    } else {
                        offer(scope, "Share the strategies") { then { shared.turnOn().says } }
                    }
                }
            }
        }
    Page(listOf(heading("Strategies")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

private fun PlaceScope.addStrategy(typed: String) =
    act {
        val path = Path(expandTilde(typed))
        if (!isRegularFile(path)) {
            prompter.error("No such file: $typed")
            return@act
        }
        val strategies = pages.setupPages.strategies
        val found = strategies.preview(readText(path))
        val problem = found.problem
        if (problem != null) {
            prompter.error(problem)
        } else {
            session.proposal =
                Proposal(
                    "Add ${found.name}",
                    listOf(found.says) + found.parts.map { "${it.path}: ${it.here} here, ${it.there} in the file" },
                    "Add it",
                    confirm = {
                        strategies.add(found.text)
                        session.catalogueState.refreshes++
                        null
                    },
                )
        }
    }

@Composable
internal fun StrategyPlace(
    scope: PlaceScope,
    ref: StrategyPageRef,
) {
    val strategies = scope.pages.setupPages.strategies
    val read = read(scope.pages.ledger, ref) { strategies.page(ref.name) }
    val page = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                add(Line(page.says))
                page.problem?.let { add(Line(it, color = ALERT)) }
                add(note("A strategy is edited as its file, in your own editor: export it, change it and add it again."))
                if (page.files.isNotEmpty()) add(heading("Files"))
                page.files.forEach { add(Line("  ${it.name}", key = "file ${it.id}", open = { scope.session.open(SourceRef(it.id)) })) }
                if (page.connections.isNotEmpty()) add(heading("Connections"))
                page.connections.forEach {
                    add(Line("  ${it.name}", key = "connection ${it.id}", open = { scope.session.open(ConnectionRef(it.id)) }))
                }
                add(heading(""))
                add(
                    Line("Export it as a file …", key = "export", open = {
                        scope.ask("Where to write it", "${page.name}.json") { typed ->
                            val text = strategies.export(page.name) ?: return@ask
                            writeText(Path(expandTilde(typed)), text)
                        }
                    }),
                )
                offer(scope, "Remove") {
                    scope.act {
                        if (scope.prompter
                                .confirm("Remove ${page.name}? It can be added again from a file or the catalogue", default = false)
                        ) {
                            strategies.remove(page.name)
                            scope.session.back()
                        }
                    }
                }
            }
        }
    Page(listOf(heading(ref.name)), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun CataloguePlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val catalogue = scope.pages.setupPages.catalogue
    val state = scope.session.catalogueState
    val search = scope.session.setupState.search(ref)
    val refreshes = state.refreshes
    val read = read(scope.pages.ledger, ref, refreshes) { catalogue?.page(refresh = refreshes > 0) }
    val page = read.value
    val lines =
        if (page == null || catalogue == null) {
            waitingLines(read)
        } else {
            buildList {
                add(scope.searchLine(search))
                add(Line("Read it again", key = "again", open = { state.refreshes++ }))
                page.problem?.let { add(Line(it, color = ALERT)) }

                fun add(lines: List<CatalogueLine>) =
                    scope.act {
                        catalogue.add(lines)?.let(scope.prompter::error)
                        state.refreshes++
                    }
                if (page.addable.isNotEmpty()) offer(scope, "Add all ${page.addable.size}") { add(page.addable) }
                if (page.updatable.isNotEmpty()) offer(scope, "Update all ${page.updatable.size}") { add(page.updatable) }
                page.matching(search.query).forEachIndexed { index, line ->
                    add(
                        Line(
                            columns("  ${line.name} · ${line.says}", line.offers.orEmpty(), scope.width),
                            key = "item $index ${line.name}",
                        ),
                    )
                    if (line.offers != null) {
                        offer(scope, line.offers.orEmpty(), "offer $index ${line.name}") {
                            when {
                                // Assets and aliases change what is matched, so what they would do is reported first.
                                line.item.entry.kind == CatalogueKind.ASSETS -> {
                                    scope.pages.runs.review { catalogue.review(line) }
                                    scope.session.goTo(Place.SOURCES)
                                }

                                line.item.state == CatalogueState.NOT_ADDED -> {
                                    add(listOf(line))
                                }

                                // What would be replaced is shown first.
                                else -> {
                                    scope.act { state.differences = line to catalogue.differences(line) }
                                }
                            }
                        }
                    }
                    state.differences?.takeIf { it.first == line }?.let {
                        partLines(it.second)
                        if (it.second.isEmpty()) add(note("      Nothing that shows differs"))
                        val take = if (line.offers == "Compare") "Take the published one" else line.offers.orEmpty()
                        offer(scope, take, "take $index") {
                            state.differences = null
                            add(listOf(line))
                        }
                    }
                }
            }
        }
    Page(listOf(heading("Catalogue")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun ConnectionsPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val connections = scope.pages.setupPages.connections
    if (connections == null) {
        Page(
            listOf(heading("Connections")),
            listOf(note("There is no credentials file here")),
            scope.session.cursor(ref),
            scope.width,
            scope.height,
        )
        return
    }
    val vault by connections.vaultState.collectAsState()
    val read = read(scope.pages.ledger, ref, vault) { connections.list() to connections.providers() }
    val value = read.value
    val lines =
        if (value == null) {
            waitingLines(read)
        } else {
            val [list, providers] = value
            buildList {
                list.forEach { connection ->
                    add(
                        Line(
                            columns("  ${connection.name} · ${connection.strategy}", connection.problem ?: connection.says, scope.width),
                            key = connection.id,
                            open = {
                                scope.session.open(ConnectionRef(connection.id))
                            },
                        ),
                    )
                }
                if (list.isEmpty()) add(note("There are none"))
                offer(scope, "Add a connection") {
                    scope.pickOne("To what?", providers.map { it to it.strategy }, null) { provider -> scope.addConnection(provider) }
                }
                offer(scope, "Bring back those the credentials file has") {
                    scope.act {
                        val restored = connections.restore()
                        if (restored == null) scope.prompter.warn("Unlock the credentials file first, with Credentials in Set-up")
                    }
                }
            }
        }
    Page(listOf(heading("Connections")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

private fun PlaceScope.addConnection(provider: ProviderChoice) =
    act {
        val connections = checkNotNull(pages.setupPages.connections)
        val steps = listOfNotNull(provider.page) + provider.steps
        if (steps.isNotEmpty()) prompter.read(provider.strategy, steps.joinToString("\n"))
        val name = prompter.text("Name", provider.strategy) ?: return@act
        val secrets = mutableMapOf<String, String>()
        for (secret in provider.secrets) secrets[secret] = prompter.secret(secret) ?: return@act
        settle(connections.add(name, provider.strategy, secrets))
    }

@Composable
internal fun ConnectionPlace(
    scope: PlaceScope,
    ref: ConnectionRef,
) {
    val connections = scope.pages.setupPages.connections
    val read = read(scope.pages.ledger, ref) { connections?.page(ref.connection) }
    val page = read.value
    val lines =
        if (page == null || connections == null) {
            waitingLines(read)
        } else {
            buildList {
                add(note(page.provider.strategy))
                page.problem?.let { add(Line(it, color = ALERT)) }
                add(heading("Downloads"))
                page.downloads.forEachIndexed { index, download ->
                    add(
                        Line(columns("  ${download.says}", download.problem.orEmpty(), scope.width), key = "download $index", open = {
                            scope.session.open(SourceRef(download.source))
                        }),
                    )
                }
                add(heading(""))
                offer(scope, "Download now") {
                    scope.pages.runs.download(connections = setOf(page.name))
                    scope.session.goTo(Place.SOURCES)
                }
                add(
                    scope.saves(
                        tick("Download when nobody is asked", page.unasked, key = "unasked") {
                            scope.act { scope.settle(connections.setUnasked(page.id, it)) }
                        },
                    ),
                )
                offer(scope, "Rename") { scope.ask("Name", page.name) { scope.settle(connections.rename(page.id, it)) } }
                offer(scope, "Replace its secrets") {
                    scope.act {
                        val secrets = mutableMapOf<String, String>()
                        for (secret in page.provider.secrets) secrets[secret] = scope.prompter.secret(secret) ?: return@act
                        scope.settle(connections.replaceSecrets(page.id, secrets))
                    }
                }
                if (page.provider.signs) {
                    offer(scope, "Make a signing key") { scope.act { scope.settle(connections.makeKey(page.id)) } }
                    add(
                        Line("Show the public key", key = "public", open = {
                            scope.act {
                                val key = connections.publicKey(page.id)
                                if (key == null) scope.prompter.warn("There is none") else scope.prompter.inform("Public key", key)
                            }
                        }),
                    )
                }
                offer(scope, "Remove") {
                    scope.act {
                        if (scope.prompter.confirm("Remove ${page.name}? Its secrets are removed too", default = false)) {
                            scope.settle(connections.remove(page.id)) { scope.session.back() }
                        }
                    }
                }
            }
        }
    Page(listOf(heading(page?.name ?: "A connection")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun FoldersPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val setup = scope.pages.setupPages
    val read = read(scope.pages.ledger, ref) { setup.folders() }
    val lines =
        buildList {
            offer(scope, "Add a folder of this device") {
                scope.ask("Path of the folder") { if (it.isNotBlank()) setup.addFolder(expandTilde(it.trim())) }
            }
            read.value?.forEach { folder ->
                add(
                    Line(columns("  ${folder.name} · ${folder.place}", folder.files, scope.width), key = folder.id, open = {
                        scope.session.open(FolderRef(folder.id))
                    }),
                )
            } ?: addAll(waitingLines(read))
        }
    Page(listOf(heading("Folders")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun AppPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val setup = scope.pages.setupPages
    var renamed by scope.session.appRenames
    val page = setup.app().also { val _ = renamed }
    val lines =
        listOf(
            scope.field("Name of this device", page.deviceName.ifEmpty { page.computersName }, key = "device") {
                setup.nameDevice(it)
                renamed++
            },
            note("Names and symbols of accounts for another database can be taken there as a file."),
        ) +
            buildList {
                add(
                    Line("Save the names to a file …", key = "export names", open = {
                        scope.ask("Where to write them", "names.json") { typed ->
                            val export = setup.names.export()
                            writeText(Path(expandTilde(typed)), export.json)
                            scope.prompter.inform("Saved", "${export.people} people and ${export.accountIdentifiers} account numbers")
                        }
                    }),
                )
                offer(scope, "Add names from a file") {
                    scope.ask("Path of the file") { typed ->
                        val path = Path(expandTilde(typed))
                        if (!isRegularFile(path)) {
                            scope.prompter.error("No such file: $typed")
                        } else {
                            val text = readText(path)
                            scope.pages.runs.review { setup.names.add(text) }
                            scope.session.goTo(Place.SOURCES)
                        }
                    }
                }
            }
    Page(listOf(heading("The app")), lines, scope.session.cursor(ref), scope.width, scope.height)
}
