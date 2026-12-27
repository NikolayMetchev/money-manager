package com.moneymanager.tui

import com.moneymanager.presenter.accounts.AccountRef
import com.moneymanager.presenter.core.PageRef
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.core.TransactionRef
import com.moneymanager.presenter.imports.FolderRef
import com.moneymanager.presenter.imports.SourceRef
import com.moneymanager.presenter.setup.AssetPageRef
import com.moneymanager.presenter.setup.CategoryRef
import com.moneymanager.presenter.setup.LocationRef
import com.moneymanager.presenter.setup.PersonRef
import com.moneymanager.presenter.setup.SetupPage
import com.moneymanager.presenter.setup.SetupRef
import com.moneymanager.presenter.setup.StrategyPageRef
import com.moneymanager.presenter.spending.UncategorisedRef
import com.moneymanager.query.TransactionFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private const val LOCK = "Locked for the test"
private const val LINES = 40
private const val STILL = 3
private val KEYS = listOf("n", "d", "a", "f", "g", "r", "s", "t", "p", "l", "i", "c", "u", "m", "y", " ")

/** Answers what is open now, if anything is. */
private suspend fun Driver.answerOne(): Boolean {
    settle()
    val asked = controller.prompter.request?.label
    when {
        // Opening another database writes nothing to this one, and leaves it.
        asked != null && "database" in asked.lowercase() -> {
            mosaic.press("Escape")
        }

        asked != null -> {
            mosaic.type("1")
            mosaic.press("Enter")
            mosaic.press("y")
        }

        session.picker != null || controller.prompter.info != null -> {
            mosaic.press("Enter")
        }

        session.proposal != null -> {
            mosaic.press("y")
        }

        else -> {
            return false
        }
    }
    return true
}

/** Answers whatever was asked, as a person who means to save would, and says whether a save was refused. */
private suspend fun Driver.answerAll() {
    var left = 4
    var more = true
    while (more && left-- > 0) more = answerOne()
    listOf("Escape", "Escape").forEach {
        if (controller.prompter.request != null || session.picker != null || session.proposal != null) mosaic.press(it)
    }
}

/** Presses every write key and Enter on the lines of a page, and returns what was refused only by the lock. */
private suspend fun Driver.sweep(
    name: String,
    keys: Boolean,
    open: () -> Unit,
): List<String> {
    val refused = mutableListOf<String>()
    var last = ""

    suspend fun back() {
        check(controller.database != null && controller.choice == null) { "$name left the database: $last" }
        open()
        settle()
    }

    suspend fun check(what: String) {
        runCatching { answerAll() }.getOrElse { error("$name, $what left the database: ${text()}") }
        checkNotNull(controller.database) { "$name, $what left the database: ${text()}" }
        val notice = controller.prompter.notice
        // An answer that is no date or number is refused anyway: only the lock says that a save was tried.
        if (notice?.message == LOCK) refused += "$name, $what: ${notice.message}"
        controller.prompter.notice = null
    }
    back()
    for (key in if (keys) KEYS else emptyList()) {
        back()
        last = "key $key"
        mosaic.press(key)
        check("key '$key'")
    }
    // What can write is an action, a tick or a field: the other lines only lead elsewhere.
    back()
    mosaic.press("Home")
    val actions = mutableListOf<Int>()
    val seen = mutableSetOf<String>()
    var before = ""
    var still = 0
    var index = 0
    // Several frames alike are the end of the page.
    while (index < LINES && still < STILL) {
        val line = chosen().trim()
        still = if (line == before) still + 1 else 0
        before = line
        if (("[" in line || ": " in line) && seen.add(line)) actions += index
        mosaic.press("ArrowDown")
        index++
    }
    for (index in actions) {
        back()
        mosaic.pressTogether(*(listOf("Home") + List(index) { "ArrowDown" }).toTypedArray())
        val line = chosen().trim()
        last = line
        mosaic.press("Enter")
        check("line '${line.take(60)}'")
    }
    return refused
}

class LockedTest {
    @Test
    fun nothingThatWritesIsOfferedOnThePlaces() =
        driven {
            ledger.lockWrites(LOCK)
            val refused =
                Place.entries.flatMap { place ->
                    sweep(place.name, keys = true) {
                        session.goTo(Place.OVERVIEW)
                        session.goTo(place)
                    }
                }
            assertEquals(emptyList(), refused)
        }

    @Test
    fun nothingThatWritesIsOfferedOnThePages() =
        driven {
            val list = pages.accounts.list(emptySet())
            val account =
                (
                    list.groups
                        .first()
                        .accounts
                        .first()
                        .ref as AccountRef
                ).account
            val payment = pages.transactions.all(TransactionFilter()).first()
            val question =
                pages.toDo
                    .list(emptySet())
                    .groups
                    .first()
                    .lines
                    .first()
                    .ref
            val comparison =
                pages.checks
                    .comparisons(emptySet())
                    .lines
                    .mapNotNull { it.ref }
            val balances =
                pages.checks
                    .balances(emptySet())
                    .part.lines
                    .mapNotNull { it.ref }
            val years =
                pages.pay
                    .list(emptySet())
                    .jobs
                    .flatMap { it.years }
            val refs: List<PageRef> =
                listOf(AccountRef(account), AboutRef(account), TransactionRef(payment), question, UncategorisedRef(allTime = true)) +
                    comparison + balances + years.take(1).map { it.ref } +
                    years.flatMap { it.toCheck + it.agreeing.take(1) }.drop(1).map { it.ref } +
                    listOf(
                        PersonRef(assertNotNull(pages.setupPages.people.named("Alex Morgan"))),
                        AssetPageRef(assertNotNull(pages.setupPages.assets.named("GBP"))),
                        CategoryRef(1),
                        LocationRef(1),
                        StrategyPageRef(
                            pages.setupPages.strategies
                                .list()
                                .first()
                                .name,
                        ),
                        SourceRef(1),
                        FolderRef(1),
                    ) +
                    SetupPage.entries
                        .filter { !it.ofDevice }
                        .map { SetupRef(it) }
            ledger.lockWrites(LOCK)
            val refused =
                refs.flatMap { ref ->
                    // Only these pages have keys of their own.
                    sweep(ref.toString(), keys = ref is AccountRef || ref is SourceRef || ref is FolderRef) {
                        session.goTo(Place.OVERVIEW)
                        session.open(ref)
                    }
                }
            assertEquals(emptyList(), refused)
        }
}
