package com.moneymanager.ui.screens.transactions

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import com.moneymanager.bigdecimal.BigDecimal
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.AssetId
import com.moneymanager.domain.model.Transfer
import com.moneymanager.ui.components.transactions.EditableAttribute
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** What the transaction dialog's fields hold, and what of it differs from the transaction being edited. */
@Stable
internal class TransactionFormState(
    val transaction: Transfer?,
    preSelectedSourceAccountId: AccountId?,
    preSelectedAssetId: AssetId?,
) {
    var sourceAccountId by mutableStateOf(transaction?.sourceAccountId ?: preSelectedSourceAccountId)
    var targetAccountId by mutableStateOf(transaction?.targetAccountId)

    // Held as the asset itself, not an id: a crypto transfer (e.g. a reconciliation copy) must keep its asset.
    var selectedAsset by mutableStateOf(transaction?.amount?.asset)
    var pickedAssetId by mutableStateOf(preSelectedAssetId)
    val currencyId: AssetId? get() = selectedAsset?.id ?: pickedAssetId
    var amount by mutableStateOf(
        transaction
            ?.amount
            ?.toDisplayValue()
            ?.toString()
            .orEmpty(),
    )
    var description by mutableStateOf(transaction?.description.orEmpty())
    var errorMessage by mutableStateOf<String?>(null)
    var isSaving by mutableStateOf(false)

    val transactionDateTime = transaction?.timestamp?.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
    private val defaultDateTime = Clock.System.now().toLocalDateTime(TimeZoneContext.System.currentTimeZone())
    var selectedDate by mutableStateOf(transactionDateTime?.date ?: defaultDateTime.date)
    var selectedHour by mutableStateOf(transactionDateTime?.hour ?: defaultDateTime.hour)
    var selectedMinute by mutableStateOf(transactionDateTime?.minute ?: defaultDateTime.minute)
    val originalSecond = transactionDateTime?.second ?: 0
    val originalNanosecond = transactionDateTime?.nanosecond ?: 0

    // The "excluded" attribute (type id = -1) is managed separately via its own checkbox.
    val originalExcludedAttr = transaction?.attributes?.find { it.attributeType.name == "excluded" }
    var isExcluded by mutableStateOf(originalExcludedAttr != null)
    var excludeReason by mutableStateOf(originalExcludedAttr?.value.orEmpty())

    // Generic attributes exclude the well-known "excluded" one — that is handled above.
    val originalAttributes = transaction?.attributes.orEmpty().filter { it.attributeType.name != "excluded" }

    // Keyed by a stable identifier: the original attribute's id, or a negative temporary one for a new attribute.
    private val originalAttributeMap =
        originalAttributes.associate { it.id to EditableAttribute(it.attributeType.name, it.value, it.groupKey) }
    var editableAttributes by mutableStateOf(originalAttributeMap)
    var nextTempId by mutableStateOf(-1L)

    var sourceError by mutableStateOf(false)
    var targetError by mutableStateOf(false)
    var currencyError by mutableStateOf(false)
    var amountError by mutableStateOf(false)
    var descriptionError by mutableStateOf(false)

    val sourceFocusRequester = FocusRequester()
    val targetFocusRequester = FocusRequester()
    val currencyFocusRequester = FocusRequester()
    val amountFocusRequester = FocusRequester()
    val descriptionFocusRequester = FocusRequester()

    val parsedAmount: BigDecimal? by derivedStateOf { runCatching { BigDecimal(amount.trim()) }.getOrNull() }

    // Helper to check if attributes have changed
    private fun hasAttributeChanges(): Boolean {
        // Check if any new attributes were added (negative IDs)
        if (editableAttributes.keys.any { it < 0 }) return true
        // Check if any original attributes were removed
        if (originalAttributeMap.keys.any { it !in editableAttributes.keys }) return true
        // Check if any attribute values changed
        return editableAttributes.any { [id, attribute] ->
            val original = originalAttributeMap[id]
            original == null || original != attribute
        }
    }

    /** In create mode, whether every required field is filled in and valid; in edit mode, whether anything changed. */
    val hasChanges: Boolean
        get() {
            val parsed = parsedAmount
            return if (transaction == null) {
                // In create mode, enable save only when all required fields are filled and valid
                sourceAccountId != null &&
                    targetAccountId != null &&
                    currencyId != null &&
                    amount.isNotBlank() &&
                    parsed != null &&
                    parsed > BigDecimal.ZERO &&
                    sourceAccountId != targetAccountId
            } else {
                sourceAccountId != transaction.sourceAccountId ||
                    targetAccountId != transaction.targetAccountId ||
                    currencyId != transaction.amount.asset.id ||
                    parsed != transaction.amount.toDisplayValue() ||
                    description != transaction.description ||
                    selectedDate != checkNotNull(transactionDateTime).date ||
                    selectedHour != transactionDateTime.hour ||
                    selectedMinute != transactionDateTime.minute ||
                    hasAttributeChanges() ||
                    isExcluded != (originalExcludedAttr != null) ||
                    (isExcluded && excludeReason != (originalExcludedAttr?.value.orEmpty()))
            }
        }

    /** Flags every invalid required field, so they all highlight at once, and moves to the first; false if any is. */
    fun validate(): Boolean {
        // A local, so it can be smart cast: a delegated property cannot.
        val parsedAmount = parsedAmount
        sourceError = sourceAccountId == null
        targetError = targetAccountId == null || (sourceAccountId != null && sourceAccountId == targetAccountId)
        currencyError = currencyId == null
        amountError = amount.isBlank() || parsedAmount == null || parsedAmount <= BigDecimal.ZERO
        descriptionError = description.isBlank()

        val valid = !(sourceError || targetError || currencyError || amountError || descriptionError)
        if (!valid) {
            errorMessage =
                when {
                    sourceAccountId == null -> "Source account is required"
                    targetAccountId == null -> "Target account is required"
                    sourceAccountId == targetAccountId -> "Source and target accounts must be different"
                    currencyId == null -> "Currency is required"
                    amount.isBlank() -> "Amount is required"
                    parsedAmount == null -> "Invalid amount"
                    parsedAmount <= BigDecimal.ZERO -> "Amount must be greater than 0"
                    else -> "Description is required"
                }
            // Move the cursor to the first invalid field; the rest stay highlighted via their flags.
            when {
                sourceError -> sourceFocusRequester.requestFocus()
                targetError -> targetFocusRequester.requestFocus()
                currencyError -> currencyFocusRequester.requestFocus()
                amountError -> amountFocusRequester.requestFocus()
                else -> descriptionFocusRequester.requestFocus()
            }
        }
        return valid
    }
}
