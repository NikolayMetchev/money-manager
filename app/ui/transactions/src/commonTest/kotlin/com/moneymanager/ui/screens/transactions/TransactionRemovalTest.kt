package com.moneymanager.ui.screens.transactions

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.domain.model.TransferId
import com.moneymanager.importengineapi.ImportBatch
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.ImportOperation
import com.moneymanager.importengineapi.ImportResult
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
internal class TransactionRemovalTest : AccountTransactionsScreenFixture() {
    @Test
    fun deleteTransaction_confirmingDeletesTheTransferThroughImportEngine() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } calls { [batch: ImportBatch] ->
                batches += batch
                ImportResult()
            }
            setContent(deleteTestContent(importEngine))
            waitForIdle()

            onNodeWithTag("deleteTransactionButton").performClick()
            waitUntilExactlyOneExists(hasText("Delete Transaction"))
            onNodeWithText("Delete").performClick()
            waitUntil(timeoutMillis = 5_000) { batches.isNotEmpty() }
            waitUntilDoesNotExist(hasText("Delete Transaction"))
            waitForIdle()

            val deleted = batches.single().transfers.single()
            assertEquals(ImportOperation.DELETE, deleted.operation)
            assertEquals(TransferId(10L), deleted.existingId)
        }
    }

    @Test
    fun deleteTransaction_cancellingLeavesTheTransferAlone() {
        runMoneyManagerComposeUiTest {
            val batches = mutableListOf<ImportBatch>()
            val importEngine = mock<ImportEngine>(MockMode.autoUnit)
            everySuspend { importEngine.import(any()) } calls { [batch: ImportBatch] ->
                batches += batch
                ImportResult()
            }
            setContent(deleteTestContent(importEngine))
            waitForIdle()

            onNodeWithTag("deleteTransactionButton").performClick()
            waitUntilExactlyOneExists(hasText("Delete Transaction"))
            onNodeWithText("Cancel").performClick()
            waitUntilDoesNotExist(hasText("Delete Transaction"))
            waitForIdle()

            assertTrue(batches.isEmpty())
        }
    }
}
