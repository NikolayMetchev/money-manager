@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilDoesNotExist
import com.moneymanager.domain.Maintenance
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.repository.ObservationReadRepository
import com.moneymanager.domain.repository.write.AccountAttributeWriteRepository
import com.moneymanager.domain.repository.write.AccountWriteRepository
import com.moneymanager.domain.repository.write.AttributeTypeWriteRepository
import com.moneymanager.domain.repository.write.CategoryWriteRepository
import com.moneymanager.domain.repository.write.PersonAccountOwnershipWriteRepository
import com.moneymanager.domain.repository.write.PersonWriteRepository
import com.moneymanager.domain.repository.write.TransactionWriteRepository
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportOperation
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.tasks.Progress
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration

/** The "Delete empty accounts" button counts, and deletes, only accounts nothing imported or booked refers to. */
class DeleteEmptyAccountsTest {
    private class RecordingEngine : ImportEngine {
        val batches = mutableListOf<ImportBatch>()

        override suspend fun import(
            batch: ImportBatch,
            onProgress: (suspend (Progress) -> Unit)?,
            batchSize: Int,
        ): ImportResult {
            batches += batch
            return ImportResult()
        }
    }

    private val now = Clock.System.now()
    private val free = Account(id = AccountId(1L), name = "Unused One", openingDate = now)
    private val alsoFree = Account(id = AccountId(2L), name = "Unused Two", openingDate = now)
    private val booked = Account(id = AccountId(3L), name = "Has Transfers", openingDate = now)
    private val observed = Account(id = AccountId(4L), name = "Named By Records", openingDate = now)

    private fun ComposeUiTest.showScreen(
        engine: RecordingEngine,
        accounts: List<Account>,
    ) {
        val accountRepository: AccountWriteRepository =
            mock(MockMode.autoUnit) {
                every { getAllAccounts() } returns flowOf(accounts)
                every { getAccountById(any()) } returns flowOf(null)
                everySuspend { accountsWithTransfers(any()) } returns setOf(booked.id)
                everySuspend { countTransfersByAccount(any()) } returns 0L
                everySuspend { getAccountIdsByAttribute(any(), any()) } returns emptySet()
            }
        val observations: ObservationReadRepository =
            mock(MockMode.autoUnit) {
                everySuspend { getAccountsWithObservations(any()) } returns setOf(observed.id)
            }
        val attributes: AccountAttributeWriteRepository =
            mock(MockMode.autoUnit) {
                every { getByAccount(any()) } returns flowOf(emptyList())
                every { getByType(any()) } returns flowOf(emptyList())
            }
        val attributeTypes: AttributeTypeWriteRepository =
            mock(MockMode.autoUnit) {
                every { getAll() } returns flowOf(emptyList())
                every { getById(any()) } returns flowOf(null)
                every { getByName(any()) } returns flowOf(null)
            }
        val categories: CategoryWriteRepository =
            mock(MockMode.autoUnit) {
                every { getAllCategories() } returns flowOf(emptyList())
                every { getCategoryBalances() } returns flowOf(emptyList())
                every { getTopLevelCategories() } returns flowOf(emptyList())
            }
        val transactions: TransactionWriteRepository =
            mock(MockMode.autoUnit) {
                every { getAccountBalances() } returns flowOf(emptyList())
                every { getAccountIdsWithTransactions() } returns flowOf(emptySet())
            }
        val people: PersonWriteRepository =
            mock(MockMode.autoUnit) { every { getAllPeople() } returns flowOf(emptyList()) }
        val ownerships: PersonAccountOwnershipWriteRepository =
            mock(MockMode.autoUnit) {
                every { getOwnershipsByAccount(any()) } returns flowOf(emptyList())
                every { getAllOwnerships() } returns flowOf(emptyList())
            }
        val maintenance: Maintenance =
            mock(MockMode.autoUnit) { everySuspend { refreshMaterializedViews() } returns Duration.ZERO }
        setContent {
            ProvideSchemaAwareScope {
                CompositionLocalProvider(LocalImportEngine provides engine) {
                    AccountsScreen(
                        accountRepository = accountRepository,
                        accountAttributeRepository = attributes,
                        attributeTypeRepository = attributeTypes,
                        categoryRepository = categories,
                        transactionRepository = transactions,
                        personRepository = people,
                        personAccountOwnershipRepository = ownerships,
                        maintenance = maintenance,
                        scrollToAccountId = null,
                        onAccountClick = {},
                        observationRepository = observations,
                    )
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun theButtonCountsOnlyAccountsNothingRefersTo() {
        runMoneyManagerComposeUiTest {
            showScreen(RecordingEngine(), listOf(free, alsoFree, booked, observed))

            waitUntilAtLeastOneExists(hasText("Delete empty accounts (2)"), timeoutMillis = 10_000)
            onNodeWithTag("deleteEmptyAccountsButton").assertIsDisplayed()
        }
    }

    @Test
    fun theButtonIsHiddenWhenEveryEmptyAccountIsNamedByRecords() {
        runMoneyManagerComposeUiTest {
            showScreen(RecordingEngine(), listOf(booked, observed))

            waitUntilAtLeastOneExists(hasText("Named By Records"), timeoutMillis = 10_000)
            waitForIdle()
            onNodeWithTag("deleteEmptyAccountsButton").assertDoesNotExist()
        }
    }

    @Test
    fun deleteAllDeletesEachEmptyAccountInOneBatch() {
        runMoneyManagerComposeUiTest {
            val engine = RecordingEngine()
            showScreen(engine, listOf(free, alsoFree, booked, observed))

            waitUntilAtLeastOneExists(hasText("Delete empty accounts (2)"), timeoutMillis = 10_000)
            onNodeWithTag("deleteEmptyAccountsButton").performClick()
            waitUntilAtLeastOneExists(hasText("Delete all"), timeoutMillis = 10_000)
            onNodeWithText("Delete all").performClick()
            waitUntil(timeoutMillis = 10_000) { engine.batches.isNotEmpty() }

            val deletes = engine.batches.single().accountsToCreate
            assertEquals(setOf(free.id, alsoFree.id), deletes.map { it.existingId }.toSet())
            assertEquals(setOf(ImportOperation.DELETE), deletes.map { it.operation }.toSet())
        }
    }

    @Test
    fun cancelLeavesTheAccountsAlone() {
        runMoneyManagerComposeUiTest {
            val engine = RecordingEngine()
            showScreen(engine, listOf(free, booked))

            waitUntilAtLeastOneExists(hasText("Delete empty accounts (1)"), timeoutMillis = 10_000)
            onNodeWithTag("deleteEmptyAccountsButton").performClick()
            waitUntilAtLeastOneExists(hasText("Cancel"), timeoutMillis = 10_000)
            onNodeWithText("Cancel").performClick()
            waitUntilDoesNotExist(hasText("Delete all"), timeoutMillis = 10_000)

            assertEquals(emptyList(), engine.batches)
        }
    }
}
