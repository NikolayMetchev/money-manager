package com.moneymanager.ui.screens.csvstrategy

import com.moneymanager.domain.model.CsvImportId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.ImportFileKind
import com.moneymanager.domain.model.csv.CsvImport
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.domain.model.csvstrategy.documentKind
import com.moneymanager.domain.model.csvstrategy.isPdfStrategy

/** The kind of staged file a strategy reads, and so the sample files its editor offers. */
enum class SampleFileKind { CSV, PDF, QIF, OFX, SQLITE }

/** The kind of sample file [strategy] is edited against. */
fun sampleFileKindOf(strategy: CsvImportStrategy): SampleFileKind =
    when {
        strategy.config.sqliteQuery != null -> SampleFileKind.SQLITE
        strategy.isPdfStrategy() -> SampleFileKind.PDF
        else -> sampleFileKindOf(strategy.documentKind()) ?: SampleFileKind.CSV
    }

/** The sample files a strategy reading [documentKind] (QIF or OFX) is edited against; null for any other strategy. */
fun sampleFileKindOf(documentKind: ImportFileKind?): SampleFileKind? =
    when (documentKind) {
        ImportFileKind.SQLITE -> SampleFileKind.SQLITE
        ImportFileKind.QIF -> SampleFileKind.QIF
        ImportFileKind.OFX -> SampleFileKind.OFX
        ImportFileKind.CSV, ImportFileKind.XLSX, ImportFileKind.PDF, null -> null
    }

/**
 * The ids of the [candidates] that match [strategyId]: the files it last imported, and those the strategy selection
 * "Import all" runs ([routedTo]) gives to it.
 */
suspend fun matchingSampleImports(
    candidates: List<CsvImport>,
    strategyId: CsvImportStrategyId,
    routedTo: suspend (CsvImport) -> CsvImportStrategyId?,
): Set<CsvImportId> =
    candidates
        .filter { it.lastAppliedStrategyId == strategyId || routedTo(it) == strategyId }
        .map { it.id }
        .toSet()
