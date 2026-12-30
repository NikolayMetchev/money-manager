package com.moneymanager.presenter.imports

import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importdirectory.changeOnCopy
import com.moneymanager.strategycatalog.CatalogueInstaller
import com.moneymanager.test.database.TEST_DEVICE
import kotlinx.coroutines.flow.first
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
}
