@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.audit

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.EntityType
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.SourceRecord
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlin.uuid.Uuid

class SourceInfoSectionTest {
    private val koinlyImport = CsvImportId(Uuid.parse("8855e3b1-54fe-4889-b60f-8d5db37915a7"))

    private fun record(
        source: Source,
        fileName: String? = null,
    ) = SourceRecord(
        id = 1,
        entityType = EntityType.TRANSFER,
        entityId = 10,
        revisionId = 1,
        source = source,
        deviceId = 1,
        deviceInfo = null,
        fileName = fileName,
        createdAt = Instant.fromEpochMilliseconds(0),
    )

    @Test
    fun sourceAndFieldUpdateIndependently() {
        runMoneyManagerComposeUiTest {
            val description = mutableStateOf("Imported transfer")
            val source = mutableStateOf<SourceRecord?>(null)
            setContent {
                FieldValueRow("Description", description.value)
                SourceInfoSection(source = source.value)
            }

            onNodeWithText("Description:").assertExists()
            onNodeWithText("Imported transfer").assertExists()
            onNodeWithText("Source data missing").assertExists()

            runOnIdle { source.value = record(Source.Reconciliation()) }
            onNodeWithText("Reconciliation").assertExists()
            onNodeWithText("Imported transfer").assertExists()

            runOnIdle { description.value = "Updated transfer" }
            onNodeWithText("Updated transfer").assertExists()
            onNodeWithText("Reconciliation").assertExists()
        }
    }

    @Test
    fun aCopyLinksToTheSourceFileRowItCopies() {
        runMoneyManagerComposeUiTest {
            val opened = mutableListOf<Pair<CsvImportId, Long>>()
            setContent {
                SourceInfoSection(
                    source = record(Source.Reconciliation(copiedFrom = Source.Csv(koinlyImport, 12)), fileName = "koinly.csv"),
                    onCsvSourceClick = { importId, row -> opened += importId to row },
                )
            }

            onNodeWithText("Reconciliation copy").assertExists()
            onNodeWithText("koinly.csv").performClick()
            onNodeWithText("12").performClick()

            assertEquals(listOf(koinlyImport to 12L, koinlyImport to 12L), opened)
        }
    }

    @Test
    fun aCopyNamesItsFileWhereNothingOpensIt() {
        runMoneyManagerComposeUiTest {
            setContent {
                SourceInfoSection(
                    source = record(Source.Reconciliation(copiedFrom = Source.Csv(koinlyImport, 12)), fileName = "koinly.csv"),
                )
            }

            onNodeWithText("Reconciliation copy").assertExists()
            onNodeWithText("koinly.csv").assertExists()
        }
    }

    @Test
    fun aReconciliationWriteWithNoCopiedRowSaysOnlyReconciliation() {
        runMoneyManagerComposeUiTest {
            setContent { SourceInfoSection(source = record(Source.Reconciliation())) }

            onNodeWithText("Reconciliation").assertExists()
            onNodeWithText("Copied from:").assertDoesNotExist()
        }
    }
}
