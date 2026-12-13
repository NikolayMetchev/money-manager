package com.moneymanager.presenter.people

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.Person
import com.moneymanager.domain.model.PersonAlias
import com.moneymanager.domain.model.PersonId
import com.moneymanager.domain.model.personNameKey
import com.moneymanager.query.PersonDetails
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class PeoplePresenterTest {
    private val alice = details(1, "Alice", accounts = listOf("Joint Savings", "Monzo Current"))
    private val bob = details(2, "Bob", accounts = listOf("Joint Savings"), aliases = listOf("Robert Jones"))
    private val carol = details(3, "Carol")

    private val snapshots = MutableStateFlow(listOf(alice, bob, carol))

    @Test
    fun showsEveryoneUntilFiltered() =
        runTest {
            present().test {
                val model = awaitUntil { it.all.isNotEmpty() }
                assertEquals(listOf(1L, 2L, 3L), model.displayedIds())
            }
        }

    @Test
    fun theNameFilterMatchesNamesAndAliasesIgnoringCaseAndPadding() =
        runTest {
            present().test {
                val model = awaitUntil { it.all.isNotEmpty() }
                model.eventSink(PeopleEvent.SetName(" CAR "))
                assertEquals(listOf(3L), awaitUntil { it.filter.nameText == " CAR " }.displayedIds())
                model.eventSink(PeopleEvent.SetName("robert"))
                assertEquals(listOf(2L), awaitUntil { it.filter.nameText == "robert" }.displayedIds())
            }
        }

    @Test
    fun theAccountFilterNarrowsTheNameFilter() =
        runTest {
            present().test {
                val model = awaitUntil { it.all.isNotEmpty() }
                model.eventSink(PeopleEvent.SetAccount("savings"))
                assertEquals(listOf(1L, 2L), awaitUntil { it.filter.accountText == "savings" }.displayedIds())
                model.eventSink(PeopleEvent.SetName("bob"))
                assertEquals(listOf(2L), awaitUntil { it.filter.nameText == "bob" }.displayedIds())
            }
        }

    @Test
    fun theScrollTargetIsShownUntilAFilterIsEdited() =
        runTest {
            val changes = mutableListOf<PeopleFilter>()
            moleculeFlow(RecompositionMode.Immediate) {
                presentPeople(snapshots, carol.person.id, PeopleFilter(nameText = "alice")) { changes += it }
            }.test {
                val model = awaitUntil { it.all.isNotEmpty() }
                assertEquals(listOf(1L, 3L), model.displayedIds())
                assertEquals(carol.person.id, model.scrollTarget)
                assertEquals(emptyList<PeopleFilter>(), changes)

                model.eventSink(PeopleEvent.SetName("alic"))
                val edited = awaitUntil { it.filter.nameText == "alic" }
                assertNull(edited.scrollTarget)
                assertEquals(listOf(1L), edited.displayedIds())
                assertEquals(listOf(PeopleFilter(nameText = "alic")), changes)
            }
        }

    @Test
    fun updatesLiveWhenTheSnapshotChanges() =
        runTest {
            present().test {
                awaitUntil { it.all.isNotEmpty() }
                snapshots.value = listOf(alice)
                assertEquals(listOf(1L), awaitUntil { it.all.size == 1 }.displayedIds())
            }
        }

    private fun present() = moleculeFlow(RecompositionMode.Immediate) { presentPeople(snapshots) }

    private suspend fun ReceiveTurbine<PeopleModel>.awaitUntil(predicate: (PeopleModel) -> Boolean): PeopleModel {
        while (true) {
            val model = awaitItem()
            if (predicate(model)) return model
        }
    }

    private fun PeopleModel.displayedIds() = displayed.map { it.person.id.id }

    private fun details(
        id: Long,
        name: String,
        accounts: List<String> = emptyList(),
        aliases: List<String> = emptyList(),
    ) = PersonDetails(
        person = Person(id = PersonId(id), firstName = name, middleName = null, lastName = null),
        accounts =
            accounts.mapIndexed { index, account ->
                Account(id = AccountId(id * 10 + index), name = account, openingDate = Instant.parse("2024-01-02T03:04:05Z"))
            },
        aliases = aliases.map { PersonAlias(alias = it, nameKey = personNameKey(it), personId = PersonId(id)) },
        merges = emptyList(),
    )
}
