@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.categories

import com.moneymanager.domain.model.Category
import com.moneymanager.domain.model.CurrencyId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.repository.write.CategoryWriteRepository
import com.moneymanager.domain.repository.write.CurrencyWriteRepository
import com.moneymanager.importengineapi.EditGate
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importer.ImportEngineImpl
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal abstract class CategoriesScreenFixture {
    // A real engine wrapping the test's category repository: edits route through it (as in production),
    // and because it delegates to [categoryRepository], the existing verifySuspend assertions still hold.
    protected fun importEngineFor(categoryRepository: CategoryWriteRepository): ImportEngine =
        ImportEngineImpl(
            transactionRepository = mock(MockMode.autoUnit),
            accountRepository = mock(MockMode.autoUnit),
            accountAttributeRepository = mock(MockMode.autoUnit),
            personRepository = mock(MockMode.autoUnit),
            personAttributeRepository = mock(MockMode.autoUnit),
            ownershipRepository = mock(MockMode.autoUnit),
            categoryRepository = categoryRepository,
            currencyRepository = mock(MockMode.autoUnit),
            cryptoRepository = mock(MockMode.autoUnit),
            tradeRepository = mock(MockMode.autoUnit),
            exchangeOrderRepository = mock(MockMode.autoUnit),
            // Every batch asks for the unidentified-counterparty type and the observations a reset or delete touches.
            attributeTypeRepository = mock(MockMode.autoUnit) { every { getByName(any()) } returns flowOf(null) },
            relationshipTypeRepository = mock(MockMode.autoUnit),
            csvImportStrategyRepository = mock(MockMode.autoUnit),
            apiImportStrategyRepository = mock(MockMode.autoUnit),
            accountMappingRepository = mock(MockMode.autoUnit),
            csvImportRepository = mock(MockMode.autoUnit),
            apiSessionRepository = mock(MockMode.autoUnit),
            settingsRepository = mock(MockMode.autoUnit),
            importDirectoryRepository = mock(MockMode.autoUnit),
            passThroughAccountRepository = mock(MockMode.autoUnit),
            holidayCalendarRepository = mock(MockMode.autoUnit),
            relationshipRepository = mock(MockMode.autoUnit),
            reconciliationLinkRepository = mock(MockMode.autoUnit),
            observationRepository =
                mock(MockMode.autoUnit) {
                    everySuspend { getRecordTransactions(any(), any()) } returns emptySet()
                    everySuspend { getVacantTransactionIds(any()) } returns emptySet()
                    everySuspend { getAccountsWithObservations(any()) } returns emptySet()
                    everySuspend { getObservationsOfTransactions(any()) } returns emptyList()
                    everySuspend { getTransactionsObservedByOtherRecords(any(), any(), any()) } returns emptySet()
                    everySuspend { getObservationsOfRecords(any()) } returns emptyList()
                    everySuspend { getReservedIds(any()) } returns emptySet()
                },
            matchScopeRepository = mock(MockMode.autoUnit),
            personOverrideRepository = mock(MockMode.autoUnit),
            importRecordRepository = mock(MockMode.autoUnit),
            reportedBalanceRepository = mock(MockMode.autoUnit),
            editGate = EditGate.AlwaysWritable,
        )

    protected val fakeCurrencyRepository: CurrencyWriteRepository =
        mock(MockMode.autoUnit) {
            every { getAllCurrencies() } returns flowOf(emptyList())
            every { getCurrencyById(any()) } returns flowOf(null)
            every { getCurrencyByCode(any()) } returns flowOf(null)
            everySuspend { upsertCurrencyByCode(any(), any(), any(), any()) } returns CurrencyId(1L)
        }

    protected fun createCategoryRepository(
        initialCategories: List<Category>,
        beforeCreate: suspend () -> Unit = {},
    ): CategoryWriteRepository {
        val flow = MutableStateFlow(initialCategories)
        return mock(MockMode.autoUnit) {
            every { getAllCategories() } returns flow
            every { getCategoryBalances() } returns flowOf(emptyList())
            every { getCategoryById(any()) } calls { [id: Long] -> flow.map { cats -> cats.find { it.id == id } } }
            every { getTopLevelCategories() } returns flow.map { cats -> cats.filter { it.parentId == null } }
            every { getCategoriesByParent(any()) } calls
                { [parentId: Long] -> flow.map { cats -> cats.filter { it.parentId == parentId } } }
            everySuspend { createCategory(any(), any()) } calls { [cat: Category, _: Source] ->
                beforeCreate()
                val newId = (flow.value.maxOfOrNull { it.id } ?: 0L) + 1
                val newCat = cat.copy(id = newId)
                flow.value += newCat
                newId
            }
            everySuspend { updateCategory(any(), any()) } calls { [cat: Category, _: Source] ->
                flow.value = flow.value.map { if (it.id == cat.id) cat else it }
            }
            everySuspend { deleteCategory(any()) } calls { [id: Long] ->
                flow.value = flow.value.filter { it.id != id }
            }
        }
    }
}
