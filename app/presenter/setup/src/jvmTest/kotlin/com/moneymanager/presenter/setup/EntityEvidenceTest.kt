package com.moneymanager.presenter.setup

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import com.moneymanager.database.Ledger
import com.moneymanager.database.integrityProblems
import com.moneymanager.importengineapi.TypedFact
import com.moneymanager.localsettings.LocalSettings
import com.moneymanager.presenter.accounts.AccountsPages
import com.moneymanager.presenter.core.DeviceMemory
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.presenter.why.FactPlaceRef
import com.moneymanager.presenter.why.WhyAction
import com.moneymanager.presenter.why.WhyPages
import com.moneymanager.sampledata.SampleSize
import com.moneymanager.sampledata.generateSampleData
import com.moneymanager.test.database.onTestDevice
import com.moneymanager.test.database.withTestLedger
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-12-20T00:00:00Z")

private class Kept : LocalSettings {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? = values[key]

    override fun putString(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    override fun remove(key: String) {
        values -= key
    }
}

private class Evidence(
    val ledger: Ledger,
    val pages: SetupPages,
    val why: WhyPages,
) {
    val database = ledger.database
}

/** Who says what about people, and what changed about them. */
class EntityEvidenceTest {
    private fun evidence(test: suspend Evidence.() -> Unit) =
        runTest {
            withTestLedger { ledger ->
                val database = ledger.database
                generateSampleData(database, SampleSize(20), seed = 1, now = NOW)
                var later = NOW.toEpochMilliseconds()
                val stamp = { Instant.fromEpochMilliseconds(++later).onTestDevice() }
                val pages = SetupPages(ledger, stamp, DeviceMemory(Kept()), "desk") {}
                Evidence(ledger, pages, WhyPages(ledger, stamp)).test()
                assertEquals(emptyList(), database.integrityProblems())
            }
        }

    private suspend fun Evidence.added(name: String): Long {
        assertIs<SaveOutcome.Saved<Preview>>(pages.people.add(name))
        return assertNotNull(pages.people.named(name))
    }

    @Test
    fun `what was typed says when and opens nothing`() =
        evidence {
            val id = added("Sam")
            assertIs<SaveOutcome.Saved<Preview>>(pages.people.addName(id, "Sammy"))

            val name =
                assertNotNull(pages.people.page(id))
                    .names
                    .single()

            assertEquals("According to you", name.says)
            val source = name.sources.single()
            assertEquals("Typed by you", source.name)
            assertNull(source.ref)
        }

    @Test
    fun `the history has each name added and removed and undoes a change`() =
        evidence {
            val id = added("Sam")
            assertIs<SaveOutcome.Saved<Preview>>(pages.people.addName(id, "Sammy"))
            assertIs<SaveOutcome.Saved<Preview>>(pages.people.rename(id, "Sam Bloggs"))
            assertIs<SaveOutcome.Saved<Preview>>(pages.people.removeFact(id, TypedFact.Name("Sammy")))

            val history = why.entityHistory(id)

            assertEquals("Name removed: Sammy", history.lines[0].differences.single())
            assertTrue("Shown as  Sammy → Sam Bloggs" in history.lines[1].differences, history.lines[1].differences.toString())
            assertEquals(listOf("Shown as  Sam → Sammy", "Name added: Sammy"), history.lines[2].differences)
            assertTrue(
                "Shown as: Sam" in history.lines.last().differences,
                history.lines
                    .last()
                    .differences
                    .toString(),
            )

            val undo = assertNotNull(history.lines[0].undo)
            assertIs<WhyAction.Undo>(undo)
            val asked = assertIs<SaveOutcome.Asks<Preview>>(why.ask(null, undo))
            assertIs<SaveOutcome.Saved<Preview>>(asked.confirm())
            assertTrue("Sammy" in assertNotNull(pages.people.page(id)).names.map { it.value })
        }

    @Test
    fun `an owner and a merge are in the history of both ends`() =
        evidence {
            val id = added("Sam")
            val other = added("Samuel")
            val account = pages.people.accountsToOwn(id).first()
            assertIs<SaveOutcome.Saved<Preview>>(pages.people.owns(other, account.id))

            val owned = why.entityHistory(other).lines.first()
            // What the account is called may be worked out afresh when something is said of it.
            val called =
                database.read.entitiesQueries
                    .entityName(account.id)
                    .awaitAsOne()
            assertTrue("Owner of $called added" in owned.differences, owned.differences.toString())
            assertTrue(
                "Owner added: Samuel" in
                    why
                        .entityHistory(account.id)
                        .lines
                        .first()
                        .differences,
            )

            val merge = assertIs<SaveOutcome.Asks<Preview>>(pages.people.merge(id, other))
            assertIs<SaveOutcome.Saved<Preview>>(merge.confirm())

            val merged = why.entityHistory(id).lines.first()
            assertTrue("Samuel was merged into it" in merged.differences, merged.differences.toString())
        }

    @Test
    fun `a name that a source gives opens at the place where it says it`() =
        evidence {
            val accounts = AccountsPages(ledger, { LocalDate(2026, 12, 20) }, { NOW.onTestDevice() })
            var placed = 0
            for (account in database.read.entitiesQueries
                .entitiesOfKind("ACCOUNT")
                .awaitAsList()) {
                assertTrue(why.entityHistory(account.id).lines.isNotEmpty())
                val ref: FactPlaceRef =
                    accounts
                        .about(account.id)
                        ?.sections
                        .orEmpty()
                        .flatMap { it.lines }
                        .flatMap { it.sources }
                        .firstNotNullOfOrNull { it.ref } ?: continue
                val place = assertNotNull(why.factPlace(ref.fact))
                assertTrue(place.rows.isNotEmpty() || place.items.isNotEmpty())
                assertTrue(place.rows.all { place.used.getValue(it).isNotEmpty() })
                assertEquals("this", place.usedFor)
                placed++
            }
            assertTrue(placed > 0)
        }
}
