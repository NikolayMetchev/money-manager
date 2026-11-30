package com.moneymanager.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

class SourceTest {
    private val row = Source.Csv(CsvImportId(Uuid.parse("8855e3b1-54fe-4889-b60f-8d5db37915a7")), 12)

    @Test
    fun openingACopyOpensTheFileRowItCopies() {
        assertEquals(row, Source.Reconciliation(copiedFrom = row).opened)
    }

    @Test
    fun openingAnyOtherSourceOpensItself() {
        assertEquals(row, row.opened)
        assertEquals(Source.Reconciliation(), Source.Reconciliation().opened)
    }

    @Test
    fun aCopyIsStoredAsAReconciliationWhateverItCopies() {
        assertEquals(SourceType.RECONCILIATION, Source.Reconciliation(copiedFrom = row).toSourceType())
    }
}
