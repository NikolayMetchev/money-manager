package com.moneymanager.tui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.moneymanager.domain.model.AssetIdentifier
import com.moneymanager.domain.model.AssetKind
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.DetailLine
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.MergedLine
import com.moneymanager.presenter.setup.NameLine
import com.moneymanager.presenter.setup.PersonRef
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

/** What a person searched each list of Set-up for. */
internal class SetupState {
    val searches = mutableMapOf<PageRef, SearchState>()

    fun search(ref: PageRef): SearchState = searches.getOrPut(ref) { SearchState() }
}

internal class SearchState {
    var query by mutableStateOf("")
}

/** A line that narrows the list below it. */
internal fun PlaceScope.searchLine(state: SearchState): Line =
    Line("Search: ${state.query}", key = "search", open = { ask("Search", state.query) { state.query = it.trim() } })

private fun MutableList<Line>.nameLines(
    scope: PlaceScope,
    lines: List<NameLine>,
    remove: (suspend (TypedFact) -> Unit)? = null,
) = lines.forEachIndexed { index, line ->
    add(Line("  ${line.kind}: ${line.value}" + if (line.says.isEmpty()) "" else " · ${line.says}", key = "name $index ${line.value}"))
    val fact = line.fact
    if (fact != null && remove != null) {
        offer(scope, "Remove ${line.value}", "remove name $index") { scope.act { remove(fact) } }
    }
}

private fun MutableList<Line>.detailLines(
    scope: PlaceScope,
    details: List<DetailLine>,
    clear: suspend (String) -> Unit,
    set: suspend (String, String) -> Unit,
) {
    add(heading("Details"))
    details.forEach { detail ->
        add(Line("  ${detail.name}: ${detail.value}", key = "detail ${detail.name}"))
        offer(scope, "Take ${detail.name} away", "no detail ${detail.name}") { scope.act { clear(detail.name) } }
    }
    offer(scope, "Add a detail") {
        scope.ask("Name of the detail") { name ->
            val value = scope.prompter.text("Value of $name", "")
            if (name.isNotBlank() && !value.isNullOrBlank()) set(name, value)
        }
    }
}

private fun MutableList<Line>.mergedLines(
    scope: PlaceScope,
    merged: List<MergedLine>,
    undo: suspend (Long) -> Unit,
) {
    if (merged.isEmpty()) return
    add(heading("Merged into it"))
    merged.forEachIndexed { index, line ->
        add(Line("  ${line.name} · ${line.says}", key = "merged $index"))
        offer(scope, "Undo the merge", "unmerge $index") { scope.act { undo(line.decision) } }
    }
}

@Composable
internal fun PeoplePlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val state = scope.session.setupState.search(ref)
    val people = scope.pages.setupPages.people
    val read = read(scope.pages.ledger, ref) { people.list() }
    val lines =
        buildList {
            add(scope.searchLine(state))
            offer(scope, "Add a person") {
                scope.ask("Name") { name -> if (name.isNotBlank()) scope.settle(people.add(name)) }
            }
            read.value?.filter { it.name.contains(state.query, ignoreCase = true) }?.forEach { person ->
                add(
                    Line(
                        columns("  ${person.name}${if (person.favourite) " ★" else ""}", person.accounts, scope.width),
                        key = person.id,
                        open = { scope.session.open(PersonRef(person.id)) },
                    ),
                )
            } ?: addAll(waitingLines(read))
        }
    Page(listOf(heading("People")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun PersonPlace(
    scope: PlaceScope,
    ref: PersonRef,
) {
    val people = scope.pages.setupPages.people
    val read = read(scope.pages.ledger, ref) { people.page(ref.person) }
    val page = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                add(note(page.since))
                page.verdict?.let { add(Line(it)) }
                listOf("Holds" to page.held, "Paid to" to page.paidTo, "Received from" to page.received).forEach { [label, figures] ->
                    if (figures.isNotEmpty()) add(Line(columns(label, figures.joinToString("  "), scope.width)))
                }
                offer(scope, "Rename") { scope.ask("Name", page.name) { scope.settle(people.rename(page.id, it)) } }
                add(
                    scope.saves(
                        tick("Favourite", page.favourite, key = "favourite") { value ->
                            scope.act { scope.settle(people.favourite(page.id, value)) }
                        },
                    ),
                )
                add(heading("Names"))
                nameLines(scope, page.names) { scope.settle(people.removeFact(page.id, it)) }
                offer(scope, "Add a name") { scope.ask("Name") { if (it.isNotBlank()) scope.settle(people.addName(page.id, it)) } }
                detailLines(
                    scope,
                    page.details,
                    { scope.settle(people.setDetail(page.id, it, null)) },
                    { name, value -> scope.settle(people.setDetail(page.id, name, value)) },
                )
                add(heading("Accounts"))
                page.accounts.forEach { account ->
                    add(
                        Line(
                            columns("  ${account.name} · ${account.about}", account.amounts.joinToString("  "), scope.width),
                            key = "account ${account.account}",
                            open = {
                                scope.session.open(account.ref)
                            },
                        ),
                    )
                }
                offer(scope, "Add an account that is theirs") {
                    scope.act {
                        val options = people.accountsToOwn(page.id)
                        scope.pickOne("Account", options.map { it.id to it.name }, null) { account ->
                            scope.act { scope.settle(people.owns(page.id, account)) }
                        }
                    }
                }
                page.years.forEach { year ->
                    add(heading("${year.year} · paid ${year.paid.joinToString("  ")} · received ${year.received.joinToString("  ")}"))
                    year.payments.forEach { payment ->
                        add(
                            Line(
                                columns("  ${payment.date} ${payment.who} · ${payment.description}", payment.amount.number, scope.width),
                                key = "payment ${year.year} ${payment.transaction}",
                                open = { scope.session.open(TransactionRef(payment.transaction)) },
                            ),
                        )
                    }
                }
                mergedLines(scope, page.merged) { scope.settle(people.undoMerge(it)) }
                add(heading(""))
                offer(scope, "Merge another into this one") {
                    scope.act {
                        val others = people.others(page.id)
                        scope.pickOne("Who is the same person?", others.map { it.id to it.name }, null) { other ->
                            scope.act { scope.settle(people.merge(page.id, other)) }
                        }
                    }
                }
                if (page.deletable) offer(scope, "Delete") { scope.act { scope.settle(people.delete(page.id)) { scope.session.back() } } }
            }
        }
    Page(listOf(heading(page?.name ?: "A person")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun AssetsPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val state = scope.session.setupState.search(ref)
    val assets = scope.pages.setupPages.assets
    val read = read(scope.pages.ledger, ref) { assets.list() }
    val lines =
        buildList {
            add(scope.searchLine(state))
            offer(scope, "Add an asset") {
                scope.ask("Code") { code ->
                    val name = scope.prompter.text("Name", "") ?: return@ask
                    scope.pickOne("Kind", AssetKind.entries.map { it to it.name.lowercase() }, null) { kind ->
                        scope.act { scope.settle(assets.add(code, name, kind)) }
                    }
                }
            }
            read.value?.forEach { group ->
                val rows = group.rows.filter { it.matches(state.query) }
                if (rows.isNotEmpty()) add(heading(group.title))
                rows.forEach { row ->
                    add(
                        Line(columns("  ${row.symbol} ${row.name}", row.held.toString(), scope.width), key = row.id, open = {
                            scope.session.open(AssetPageRef(row.id))
                        }),
                    )
                }
            } ?: addAll(waitingLines(read))
        }
    Page(listOf(heading("Assets")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun AssetPlace(
    scope: PlaceScope,
    ref: AssetPageRef,
) {
    val assets = scope.pages.setupPages.assets
    val read = read(scope.pages.ledger, ref) { assets.page(ref.asset) }
    val page = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            buildList {
                add(Line(columns(page.name, page.held.toString(), scope.width)))
                page.verdict?.let { add(Line(it)) }
                offer(scope, "Rename") { scope.ask("Name", page.name) { scope.settle(assets.rename(page.id, it)) } }
                add(
                    scope.saves(
                        scope
                            .choiceField(
                                "Kind",
                                page.kind?.name?.lowercase() ?: "unknown",
                                AssetKind.entries.map { it to it.name.lowercase() },
                                page.kind,
                            ) {
                                scope.act { scope.settle(assets.setKind(page.id, it)) }
                            },
                    ),
                )
                add(
                    scope.saves(
                        scope.field("Decimal places", page.decimals?.toString().orEmpty(), key = "decimals") { typed ->
                            val number = typed.toIntOrNull()
                            if (number ==
                                null
                            ) {
                                scope.prompter.error("That is not a number")
                            } else {
                                scope.settle(assets.setDecimals(page.id, number))
                            }
                        },
                    ),
                )
                add(heading("Holdings"))
                (page.holdings + page.emptied).forEachIndexed { index, holding ->
                    add(
                        Line(
                            columns("  ${holding.account} · ${holding.owners}", holding.amount.number, scope.width),
                            key = "holding $index",
                            open = {
                                scope.session.open(holding.ref)
                            },
                        ),
                    )
                }
                add(heading("Names and codes"))
                nameLines(scope, page.names) { scope.settle(assets.removeFact(page.id, it)) }
                page.symbols.forEach { symbol ->
                    offer(scope, "Show it as ${symbol.value}", "show ${symbol.type} ${symbol.value}") {
                        scope.act { scope.settle(assets.showAs(page.id, symbol)) }
                    }
                }
                offer(scope, "Add a name") {
                    scope.ask("Name") { if (it.isNotBlank()) scope.settle(assets.addFact(page.id, TypedFact.Name(it.trim()))) }
                }
                offer(scope, "Add a currency code") {
                    scope.ask("Currency code") {
                        if (it.isNotBlank()) {
                            scope
                                .settle(assets.addFact(page.id, TypedFact.AssetId(AssetIdentifier.CurrencyCode(it.trim()))))
                        }
                    }
                }
                offer(scope, "Add a ticker") {
                    scope.ask("Ticker") {
                        if (it.isNotBlank()) scope.settle(assets.addFact(page.id, TypedFact.AssetId(AssetIdentifier.Ticker(it.trim()))))
                    }
                }
                detailLines(
                    scope,
                    page.details,
                    { scope.settle(assets.setDetail(page.id, it, null)) },
                    { name, value -> scope.settle(assets.setDetail(page.id, name, value)) },
                )
                mergedLines(scope, page.merged) { scope.settle(assets.undoMerge(it)) }
                add(heading(""))
                offer(scope, "Merge another into this one") {
                    scope.act {
                        val others = assets.others(page.id)
                        scope.pickOne("Which is the same asset?", others.map { it.id to it.name }, null) { other ->
                            scope.act { scope.settle(assets.merge(page.id, other)) }
                        }
                    }
                }
                if (page.deletable) offer(scope, "Delete") { scope.act { scope.settle(assets.delete(page.id)) { scope.session.back() } } }
            }
        }
    Page(listOf(heading(page?.symbol ?: "An asset")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun CategoriesPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val categories = scope.pages.setupPages.categories
    val read = read(scope.pages.ledger, ref) { categories.tree() }
    val tree = read.value
    val lines =
        buildList {
            offer(scope, "Add a category") {
                scope.ask("Name") { if (it.isNotBlank()) scope.settle(categories.add(it, null)) }
            }
            tree?.lines?.forEach { line ->
                add(
                    Line(
                        columns(
                            "  ${"  ".repeat(line.depth)}${line.name}",
                            if (line.payments == 1) "1 payment" else "${line.payments} payments",
                            scope.width,
                        ),
                        key = line.id,
                        open = {
                            scope.session.open(CategoryRef(line.id))
                        },
                    ),
                )
            } ?: addAll(waitingLines(read))
        }
    Page(listOf(heading("Categories")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun CategoryPlace(
    scope: PlaceScope,
    ref: CategoryRef,
) {
    val categories = scope.pages.setupPages.categories
    val read = read(scope.pages.ledger, ref) { categories.tree() }
    val tree = read.value
    val line = tree?.line(ref.category)
    val lines =
        if (tree == null || line == null) {
            waitingLines(read)
        } else {
            buildList {
                add(Line(tree.path(line.id)))
                add(note(if (line.payments == 1) "1 payment" else "${line.payments} payments"))
                offer(scope, "Rename") { scope.ask("Name", line.name) { scope.settle(categories.change(line.id, it, line.parent)) } }
                offer(scope, "Put it inside another") {
                    val places = listOf<Pair<Long?, String>>(null to "At the top") + tree.places(line.id).map { it.id to tree.path(it.id) }
                    scope.pickOne("Inside", places, line.parent) { parent ->
                        scope.act { scope.settle(categories.change(line.id, line.name, parent)) }
                    }
                }
                offer(scope, "Add one inside it") {
                    scope.ask("Name") { if (it.isNotBlank()) scope.settle(categories.add(it, line.id)) }
                }
                offer(scope, "Remove") {
                    val others =
                        listOf<Pair<Long?, String>>(null to "No category") + tree.places(line.id).map { it.id to tree.path(it.id) }
                    scope.pickOne("Its payments go to", others, null) { replacement ->
                        scope.act { scope.settle(categories.remove(line.id, replacement)) { scope.session.back() } }
                    }
                }
            }
        }
    Page(listOf(heading(line?.name ?: "A category")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun LocationsPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val places = scope.pages.setupPages.places
    val read = read(scope.pages.ledger, ref) { places.list() }
    val lines =
        buildList {
            offer(scope, "Add a location") {
                scope.ask("Name") { name ->
                    val zone = scope.prompter.text("Time zone", "Europe/London") ?: return@ask
                    scope.settle(places.save(name, zone, emptySet(), setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)))
                }
            }
            read.value?.forEach { location ->
                add(
                    Line(
                        columns(
                            "  ${location.name}${if (location.isDefault) " (the default)" else ""} · ${location.zone}",
                            location.accounts,
                            scope.width,
                        ),
                        key = location.id,
                        open = { scope.session.open(LocationRef(location.id)) },
                    ),
                )
            } ?: addAll(waitingLines(read))
        }
    Page(listOf(heading("Locations")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun LocationPlace(
    scope: PlaceScope,
    ref: LocationRef,
) {
    val places = scope.pages.setupPages.places
    val read = read(scope.pages.ledger, ref) { places.page(ref.location) }
    val page = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            fun save(
                zone: String = page.zone,
                holidays: Set<LocalDate> = page.holidays.toSet(),
                weekend: Set<DayOfWeek> = page.weekend,
            ) = scope.act { scope.settle(places.save(page.name, zone, holidays, weekend)) }
            buildList {
                add(scope.saves(scope.field("Time zone", page.zone, key = "zone") { save(zone = it) }))
                add(
                    scope.saves(
                        tick("The default location", page.isDefault, key = "default") {
                            if (it) scope.act { scope.settle(places.defaultLocation(page.id)) }
                        },
                    ),
                )
                add(heading("Weekend"))
                DayOfWeek.entries.forEach { day ->
                    val name = day.name.lowercase().replaceFirstChar { it.uppercase() }
                    add(
                        scope.saves(
                            tick(name, day in page.weekend, key = "day $day") {
                                save(weekend = if (it) page.weekend + day else page.weekend - day)
                            },
                        ),
                    )
                }
                page.kept?.let { add(note(it)) }
                add(heading("Holidays"))
                offer(scope, "Add a holiday") {
                    scope.askDate("Holiday", null) { date -> if (date != null) save(holidays = page.holidays.toSet() + date) }
                }
                page.years.forEach { [year, days] ->
                    add(note("  $year"))
                    days.forEach { day ->
                        add(Line("    $day", key = "holiday $day"))
                        offer(scope, "Take $day away", "no holiday $day") { save(holidays = page.holidays.toSet() - day) }
                    }
                }
                add(heading("Accounts that keep it"))
                page.accounts.forEach { add(Line("  $it")) }
                offer(scope, "Remove the location") { scope.act { scope.settle(places.remove(page.id)) { scope.session.back() } } }
            }
        }
    Page(listOf(heading(page?.name ?: "A location")), lines, scope.session.cursor(ref), scope.width, scope.height)
}

@Composable
internal fun DefaultsPlace(
    scope: PlaceScope,
    ref: PageRef,
) {
    val places = scope.pages.setupPages.places
    val read = read(scope.pages.ledger, ref) { places.defaults() }
    val page = read.value
    val lines =
        if (page == null) {
            waitingLines(read)
        } else {
            listOf(
                scope
                    .choiceField(
                        "Default currency",
                        page.currency?.name ?: "not chosen",
                        page.currencies.map { it.id to it.name },
                        page.currency?.id,
                    ) {
                        scope.act { scope.settle(places.defaultCurrency(it)) }
                    },
                scope
                    .choiceField(
                        "Default location",
                        page.location?.name ?: "not chosen",
                        page.locations.map { it.id to it.name },
                        page.location?.id,
                    ) {
                        scope.act { scope.settle(places.defaultLocation(it)) }
                    },
            ).map(scope::saves)
        }
    Page(listOf(heading("Defaults")), lines, scope.session.cursor(ref), scope.width, scope.height)
}
