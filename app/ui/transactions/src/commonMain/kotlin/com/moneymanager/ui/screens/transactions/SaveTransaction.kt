package com.moneymanager.ui.screens.transactions

import com.moneymanager.domain.model.AttributeTypeId
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Money
import com.moneymanager.domain.model.NewAttribute
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.Transfer
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.importengineapi.AccountRef
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportOperation
import com.moneymanager.importengineapi.ImportTransfer
import com.moneymanager.importengineapi.getOrCreateAttributeType
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/** Writes the form as an update of the transaction it edits, or as a new one. */
internal suspend fun saveTransaction(
    form: TransactionFormState,
    importEngine: ImportEngine,
    currencyRepository: CurrencyReadRepository,
) {
    val transaction = form.transaction
    // Get the currency object from repository
    val currency =
        form.selectedAsset
            ?: form.pickedAssetId?.let { currencyRepository.getCurrencyById(CurrencyId(it.id)).first() }
            ?: error("Currency not found")

    val timestamp =
        form.selectedDate
            .atTime(form.selectedHour, form.selectedMinute, form.originalSecond, form.originalNanosecond)
            .toInstant(TimeZoneContext.System.currentTimeZone(), TransitionHandler.USE_OFFSET_BEFORE)

    if (transaction != null) {
        // EDIT MODE: Update existing transaction
        // Check if transfer fields actually changed
        val transferFieldsChanged =
            form.sourceAccountId != transaction.sourceAccountId ||
                form.targetAccountId != transaction.targetAccountId ||
                form.currencyId != transaction.amount.asset.id ||
                form.parsedAmount != transaction.amount.toDisplayValue() ||
                form.description.trim() != transaction.description ||
                timestamp != transaction.timestamp

        // Build the transfer object if fields changed
        val updatedTransfer =
            if (transferFieldsChanged) {
                Transfer(
                    id = transaction.id,
                    timestamp = timestamp,
                    description = form.description.trim(),
                    sourceAccountId = checkNotNull(form.sourceAccountId),
                    targetAccountId = checkNotNull(form.targetAccountId),
                    amount = Money.fromDisplayValue(checkNotNull(form.parsedAmount), currency),
                )
            } else {
                null
            }

        // Build attribute change data structures
        val originalIds = form.originalAttributes.map { it.id }.toSet()
        val editableIds = form.editableAttributes.keys
        val deletedAttributeIds = (originalIds - editableIds).toMutableSet()

        // Build updated attributes map (id -> NewAttribute)
        val updatedAttributes = mutableMapOf<Long, NewAttribute>()
        form.editableAttributes.filter { [id, _] -> id > 0 }.forEach { [id, attribute] ->
            val [typeName, value, groupKey] = attribute
            val original = form.originalAttributes.find { it.id == id }
            if (original != null) {
                val typeChanged = original.attributeType.name != typeName
                val valueChanged = original.value != value
                if (typeChanged || valueChanged) {
                    val typeId = importEngine.getOrCreateAttributeType(typeName)
                    updatedAttributes[id] = NewAttribute(typeId, value, groupKey)
                }
            }
        }

        // Build new attributes list
        val newAttributes = mutableListOf<NewAttribute>()
        form.editableAttributes.filter { [id, _] -> id < 0 }.forEach { [_, attribute] ->
            val [typeName, value, groupKey] = attribute
            if (typeName.isNotBlank() && value.isNotBlank()) {
                val typeId = importEngine.getOrCreateAttributeType(typeName)
                newAttributes.add(NewAttribute(typeId, value, groupKey))
            }
        }

        // Handle the "excluded" attribute (well-known id = -1)
        when {
            form.isExcluded && form.originalExcludedAttr == null -> {
                newAttributes.add(NewAttribute(AttributeTypeId(-1), form.excludeReason))
            }

            form.isExcluded && form.excludeReason != checkNotNull(form.originalExcludedAttr).value -> {
                updatedAttributes[form.originalExcludedAttr.id] =
                    NewAttribute(AttributeTypeId(-1), form.excludeReason)
            }

            !form.isExcluded && form.originalExcludedAttr != null -> {
                deletedAttributeIds.add(form.originalExcludedAttr.id)
            }
        }

        // One UPDATE intent: transfer fields + attribute deltas, applied
        // atomically (one revision bump) by the engine.
        importEngine.import(
            ImportBatch.manualEdits(
                transfers =
                    listOf(
                        ImportTransfer(
                            source = Source.Manual,
                            operation = ImportOperation.UPDATE,
                            existingId = transaction.id,
                            // Null when only attributes changed (no transfer-field update).
                            // When fields didn't change, updatedTransfer is null so
                            // from/to/timestamp/amount are all null; the engine's
                            // toUpdatedTransfer() then returns null (attribute-only
                            // update) and this "" description is never written.
                            fromAccount = updatedTransfer?.let { AccountRef.Existing(it.sourceAccountId) },
                            toAccount = updatedTransfer?.let { AccountRef.Existing(it.targetAccountId) },
                            timestamp = updatedTransfer?.timestamp,
                            description = updatedTransfer?.description.orEmpty(),
                            amount = updatedTransfer?.amount,
                            deletedAttributeIds = deletedAttributeIds,
                            updatedAttributes = updatedAttributes,
                            attributes = newAttributes,
                        ),
                    ),
            ),
        )
    } else {
        // CREATE MODE: build attributes to save (only non-blank ones).
        val attributesToSave =
            form.editableAttributes
                .filter { [_, attr] -> attr.typeName.isNotBlank() && attr.value.isNotBlank() }
                .map { [_, attr] ->
                    val typeId = importEngine.getOrCreateAttributeType(attr.typeName.trim())
                    NewAttribute(typeId, attr.value.trim(), attr.groupKey)
                }.toMutableList()

        if (form.isExcluded) {
            attributesToSave.add(NewAttribute(AttributeTypeId(-1), form.excludeReason))
        }

        importEngine.import(
            ImportBatch.manualEdits(
                transfers =
                    listOf(
                        ImportTransfer(
                            source = Source.Manual,
                            fromAccount = AccountRef.Existing(checkNotNull(form.sourceAccountId)),
                            toAccount = AccountRef.Existing(checkNotNull(form.targetAccountId)),
                            timestamp = timestamp,
                            description = form.description.trim(),
                            amount = Money.fromDisplayValue(checkNotNull(form.parsedAmount), currency),
                            attributes = attributesToSave,
                        ),
                    ),
            ),
        )
    }
}
