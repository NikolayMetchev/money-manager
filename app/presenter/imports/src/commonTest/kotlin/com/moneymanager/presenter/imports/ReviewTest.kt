package com.moneymanager.presenter.imports

import com.moneymanager.domain.model.EntityCatalogue
import com.moneymanager.domain.model.Fact
import com.moneymanager.domain.model.PersonRecord
import com.moneymanager.domain.model.catalogueJson
import com.moneymanager.importdirectory.changeOnCopy
import com.moneymanager.strategycatalog.CatalogueInstaller
import com.moneymanager.test.database.TEST_DEVICE
import kotlin.test.Test
import kotlin.test.assertNotNull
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
}
