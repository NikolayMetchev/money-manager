package com.moneymanager.ui.screens.csvstrategy

import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.DeviceInfo
import com.moneymanager.domain.model.csv.CsvImport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlin.uuid.Uuid

class MatchingSampleImportsTest {
    private val strategy = CsvImportStrategyId(Uuid.random())
    private val other = CsvImportStrategyId(Uuid.random())

    private fun staged(
        name: String,
        lastApplied: CsvImportStrategyId? = null,
    ) = CsvImport(
        id = CsvImportId(Uuid.random()),
        tableName = "csv_import_$name",
        originalFileName = "$name.csv",
        importTimestamp = Instant.fromEpochMilliseconds(0),
        rowCount = 0,
        columnCount = 0,
        columns = emptyList(),
        deviceInfo = DeviceInfo.Jvm("os", "machine"),
        fileChecksum = name,
        fileLastModified = Instant.fromEpochMilliseconds(0),
        lastAppliedStrategyId = lastApplied,
    )

    @Test
    fun `a file matches when the strategy imported it or selection routes it there`() =
        runTest {
            val imported = staged("imported", lastApplied = strategy)
            val routed = staged("routed")
            val routedElsewhere = staged("elsewhere")
            val importedByOther = staged("other", lastApplied = other)
            val routes = mapOf(routed.id to strategy, routedElsewhere.id to other, importedByOther.id to other)

            val matching =
                matchingSampleImports(listOf(imported, routed, routedElsewhere, importedByOther), strategy) { routes[it.id] }

            assertEquals(setOf(imported.id, routed.id), matching)
        }
}
