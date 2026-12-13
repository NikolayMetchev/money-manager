package com.moneymanager.ui.screens.csvstrategy.editor

import androidx.compose.runtime.Composable
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AttributeType
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.csv.CsvColumn
import com.moneymanager.domain.model.csv.CsvRow
import com.moneymanager.domain.repository.AccountReadRepository
import com.moneymanager.domain.repository.CategoryReadRepository
import com.moneymanager.domain.repository.CurrencyReadRepository
import com.moneymanager.domain.repository.PersonReadRepository

/** The selected tab's fields. */
@Composable
internal fun EditorTabContent(
    state: CsvStrategyEditorState,
    csvColumns: List<CsvColumn>,
    rows: List<CsvRow>,
    pdfPreview: PdfLinesPreview?,
    isEditMode: Boolean,
    existingAttributeTypes: List<AttributeType>,
    accountMappings: List<AccountMapping>,
    accounts: List<Account>,
    accountRepository: AccountReadRepository,
    categoryRepository: CategoryReadRepository,
    personRepository: PersonReadRepository,
    currencyRepository: CurrencyReadRepository,
    sampleFile: SampleFileControl,
    onEditAccountMapping: (AccountMapping) -> Unit,
    onDeleteAccountMapping: (AccountMapping) -> Unit,
    onAddAccountMapping: () -> Unit,
) {
    val firstRow = rows.firstOrNull()
    when (state.selectedTab) {
        EditorTab.GENERAL -> {
            GeneralTab(
                state = state,
                csvColumns = csvColumns,
                rows = rows,
                firstRow = firstRow,
                enabled = !state.isSaving,
                sampleFile = sampleFile,
            )
        }

        EditorTab.ACCOUNTS -> {
            AccountsTab(
                state = state,
                enabled = !state.isSaving,
                accountRepository = accountRepository,
                categoryRepository = categoryRepository,
                personRepository = personRepository,
            )
        }

        EditorTab.AMOUNT_DATE -> {
            AmountDateTab(
                state = state,
                csvColumns = csvColumns,
                rows = rows,
                firstRow = firstRow,
                enabled = !state.isSaving,
                currencyRepository = currencyRepository,
                sampleFile = sampleFile,
            )
        }

        EditorTab.RULES -> {
            RulesTab(
                state = state,
                csvColumns = csvColumns,
                firstRow = firstRow,
                enabled = !state.isSaving,
                pdfPreview = pdfPreview,
                sampleFile = sampleFile,
            )
        }

        EditorTab.ADVANCED -> {
            AdvancedTab(
                state = state,
                csvColumns = csvColumns,
                firstRow = firstRow,
                enabled = !state.isSaving,
                existingAttributeTypes = existingAttributeTypes,
                isEditMode = isEditMode,
                accountMappings = accountMappings,
                accounts = accounts,
                onEditAccountMapping = onEditAccountMapping,
                onDeleteAccountMapping = onDeleteAccountMapping,
                onAddAccountMapping = onAddAccountMapping,
            )
        }
    }
}
