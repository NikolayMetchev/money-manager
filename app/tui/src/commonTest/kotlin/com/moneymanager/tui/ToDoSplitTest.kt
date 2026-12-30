package com.moneymanager.tui

import com.moneymanager.database.LedgerDatabase
import com.moneymanager.importengineapi.EntityKind
import com.moneymanager.importer.createEntity
import com.moneymanager.presenter.core.Place
import com.moneymanager.presenter.todo.QuestionPage
import com.moneymanager.test.database.onTestDevice
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.time.Instant

private val AT = Instant.parse("2026-12-01T00:00:00Z")

/** A name that two accounts have, with [payments] to it, and a person of that name if [person]. */
private suspend fun LedgerDatabase.nameOfTwoAccounts(
    payments: Int,
    person: Boolean,
) {
    if (person) createEntity(EntityKind.PERSON, "Jo Bloggs", AT.onTestDevice())
    repeat(2) { createEntity(EntityKind.ACCOUNT, "Jo Bloggs", AT.onTestDevice()) }
    addStatement(
        (1..payments).map { Paid("2026-11-${it.toString().padStart(2, '0')}", "Movement $it", "Current", "Jo Bloggs", "$it") },
    )
}

private suspend fun Driver.openSplit(): QuestionPage {
    val line =
        pages.toDo
            .list(emptySet())
            .groups
            .flatMap { it.lines }
            .single { it.title == "Which account is Jo Bloggs?" }
    session.goTo(Place.TO_DO)
    session.open(line.ref)
    settle()
    see(line.title)
    return assertNotNull(pages.toDo.question(line.ref.question))
}

private suspend fun Driver.left(): Int =
    pages.toDo
        .list(emptySet())
        .groups
        .flatMap { it.lines }
        .single { it.title == "Which account is Jo Bloggs?" }
        .let { assertNotNull(pages.toDo.question(it.ref.question, payments = 100)).said.size }

class ToDoSplitTest {
    @Test
    fun paymentsOfAPersonsNameAreGivenToAccounts() =
        driven(seed = false) {
            database.nameOfTwoAccounts(payments = 4, person = true)
            val split = assertNotNull(openSplit().split)
            enter("[ ] ${split.groups.first().label}")
            choose("[x] ${split.groups.first().label}")
            enter("[x] ${split.groups.first().label}")
            enter("[ ] ${split.lines.first().date}")
            enter("Or the name of a new account")
            answer("Joint", to = "new account")
            enter("[Give 1 payment to Joint]")
            saved("one payment to be given") { left() == 3 }

            openSplit()
            enter("[ ] ${assertNotNull(openSplit().split).lines.first().date}")
            enter("Those ticked are")
            pick("Current", title = "Those ticked are")
            enter("[Give 1 payment to Current]")
            saved("another to be given") { left() == 2 }
        }

    @Test
    fun aNameThatIsNobodysIsSplitOnlyWhenAsked() =
        driven(seed = false) {
            database.nameOfTwoAccounts(payments = 2, person = false)
            openSplit()
            enter("[Only some of these are one account")
            see("Give some of them to an account")
        }
}
