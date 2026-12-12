package com.moneymanager.importer

import com.moneymanager.bigdecimal.BigInteger
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.observation.AttributeOverride
import com.moneymanager.domain.model.observation.MaterializedTransaction
import com.moneymanager.domain.model.observation.ObservationAttribute
import com.moneymanager.domain.model.observation.ObservedAssetId
import com.moneymanager.domain.model.observation.ObservedValues
import com.moneymanager.importengineapi.MaterializationConflict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class MaterializerConflictsTest {
    private val note = AttributeTypeId(1)
    private val values =
        ObservedValues.Transfer(
            timestamp = Instant.parse("2026-01-02T03:04:05Z"),
            description = "coffee",
            sourceAccountId = AccountId(1),
            targetAccountId = AccountId(2),
            assetId = ObservedAssetId(1),
            amount = BigInteger("100"),
        )

    private fun merged(value: String) = MaterializedTransaction(values, setOf(ObservationAttribute(note, "", value)))

    @Test
    fun `an overridden attribute whose import value changed is a conflict`() {
        val conflicts =
            Materializer.conflicts(
                transactionId = 7,
                before = merged("imported"),
                after = merged("revised"),
                overrides = TransactionOverrides(attributes = listOf(AttributeOverride.Set(note, "", "mine"))),
            )

        assertEquals(
            listOf(
                MaterializationConflict(
                    transactionId = 7,
                    subject = MaterializationConflict.Subject.Attribute(note, ""),
                    overrideValue = "mine",
                    importBefore = "imported",
                    importAfter = "revised",
                ),
            ),
            conflicts,
        )
    }
}
