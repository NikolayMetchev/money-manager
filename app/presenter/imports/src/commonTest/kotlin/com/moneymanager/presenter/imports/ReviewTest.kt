package com.moneymanager.presenter.imports

import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importdirectory.changeOnCopy
import com.moneymanager.presenter.parts.Preview
import com.moneymanager.presenter.parts.SAVE_STALE
import com.moneymanager.presenter.parts.SaveOutcome
import com.moneymanager.strategycatalog.CatalogueInstaller
import com.moneymanager.test.database.TEST_DEVICE
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val AT = Instant.parse("2026-12-20T00:00:00Z")

class ReviewTest {
    @Test
    fun `what is reviewed is reported and not yet saved`() =
        sources {
            val people = EntityCatalogue("People", people = listOf(PersonRecord(listOf(Fact("Jo Bloggs")))))

            val view =
                report {
                    runs.review {
                        ledger.changeOnCopy {
                            CatalogueInstaller(it, TEST_DEVICE) { AT }.previewEntities(catalogueJson.encodeToString(people))
                        }
                    }
                }

            assertNotNull(view.confirm, view.toString())
        }

    @Test
    fun `background reviews stay separate and stale previews require fresh approval`() =
        sources {
            suspend fun preview(name: String) =
                ledger.changeOnCopy {
                    val people = EntityCatalogue("People", people = listOf(PersonRecord(listOf(Fact(name)))))
                    CatalogueInstaller(it, TEST_DEVICE) { AT }.previewEntities(catalogueJson.encodeToString(people))
                }

            runs.review("Add Jo") { preview("Jo Bloggs") }
            runs.review("Add Sam") { preview("Sam Bloggs") }
            val entries = runs.reviews.entries
            val ready = entries.first { all -> all.size == 2 && all.values.all { it.state is RunState.Shown } }
            val [jo, sam] = ready.keys.toList()

            report { runs.review { preview("Alex Bloggs") } }
            runs.dismiss()
            assertEquals(ready, entries.value)

            (ready.getValue(jo).state as RunState.Shown).view.confirm.press()
            entries.first { it.getValue(jo).applied }
            assertFalse(entries.value.getValue(sam).applied)

            val original = ready.getValue(sam).state as RunState.Shown
            original.view.confirm.press()
            val updated =
                entries
                    .first {
                        val state = it.getValue(sam).state
                        state is RunState.Shown && state !== original
                    }.getValue(sam)
            assertFalse(updated.applied)
            val fresh = (updated.state as RunState.Shown).view
            assertTrue(fresh.verdict.contains("This report was updated"))
            fresh.confirm.press()
            entries.first { it.getValue(sam).applied }
        }

    @Test
    fun `an edit that went stale is asked again before it is saved`() =
        sources {
            var asked = 0
            val saved = CompletableDeferred<Unit>()

            fun ask(confirm: suspend () -> SaveOutcome<Preview>) = SaveOutcome.Asks(Preview("Owner", listOf("Jo owns it")), confirm)

            runs.reviews.prepareEdit(
                "Change the owner",
                { if (asked++ == 0) ask { SaveOutcome.Refused(SAVE_STALE) } else ask { SaveOutcome.Saved() } },
                { assertTrue(saved.complete(Unit)) },
            )
            val ref = runs.reviews.only()

            runs.reviews
                .shown(ref)
                .confirm
                .press()
            val fresh = runs.reviews.shown(ref) { it.verdict.startsWith("The ledger changed") }
            assertFalse(saved.isCompleted)

            fresh.confirm.press()
            val done = runs.reviews.shown(ref) { it.confirm == null }
            saved.await()

            done.dismiss.press()
            assertTrue(
                runs.reviews.entries.value
                    .isEmpty(),
            )
        }

    @Test
    fun `an edit that fails stays until it is prepared again or discarded`() =
        sources {
            var asked = 0
            runs.reviews.prepareEdit(
                "Change the owner",
                {
                    when (asked++) {
                        0 -> SaveOutcome.Refused("It is locked")
                        1 -> error("It broke")
                        else -> SaveOutcome.Saved()
                    }
                },
                {},
            )
            val ref = runs.reviews.only()
            assertEquals("It is locked", runs.reviews.message(ref).says)

            runs.reviews.entries.value
                .getValue(ref)
                .retry
                .press()
            assertEquals("It broke", runs.reviews.message(ref) { it.says != "It is locked" }.says)

            runs.reviews.discard(ref)
            assertTrue(
                runs.reviews.entries.value
                    .isEmpty(),
            )
        }

    @Test
    fun `preparing and applying can be stopped and tried again`() =
        sources {
            runs.reviews.prepareEdit("Never worked out", { awaitCancellation() }, {})
            val waiting = runs.reviews.only()
            // What is being worked on can't be thrown away.
            runs.reviews.discard(waiting)
            runs.reviews.stop(waiting)
            assertEquals("Preparation was stopped", runs.reviews.message(waiting).says)
            runs.reviews.discard(waiting)

            runs.reviews.prepareEdit(
                "Never applied",
                { SaveOutcome.Asks(Preview("Owner", emptyList())) { awaitCancellation() } },
                {},
            )
            val ref = runs.reviews.only()
            val ready = runs.reviews.shown(ref)
            ready.confirm.press()
            runs.reviews.stop(ref)
            assertEquals(ready, runs.reviews.shown(ref))
        }
}

private fun Reviews.only() =
    entries.value.keys
        .single()

private suspend fun Reviews.shown(
    ref: ReviewRef,
    matches: (ReportView) -> Boolean = { true },
): ReportView =
    entries
        .mapNotNull { (it[ref]?.state as? RunState.Shown)?.view?.takeIf(matches) }
        .first()

private suspend fun Reviews.message(
    ref: ReviewRef,
    matches: (RunState.Message) -> Boolean = { true },
): RunState.Message =
    entries
        .mapNotNull { (it[ref]?.state as? RunState.Message)?.takeIf(matches) }
        .first()

private fun Reviews.stop(ref: ReviewRef) =
    (
        entries.value
            .getValue(ref)
            .state as RunState.Working
    ).stop
        .press()
