package com.moneymanager.ui.screens.apistrategy

import com.moneymanager.database.json.ApiStrategyExportCodec
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.model.apistrategy.export.ApiStrategyExportMapper
import com.moneymanager.domain.repository.ApiImportStrategyReadRepository
import com.moneymanager.importengineapi.ImportEngine
import com.moneymanager.importengineapi.createApiStrategy
import com.moneymanager.importengineapi.updateApiStrategy
import kotlinx.coroutines.flow.first
import kotlin.time.Clock
import kotlin.uuid.Uuid

// A portable export is the same distribution format the catalog publishes, so a strategy can be tried before it is
// published to the catalog.
internal fun encodeApiStrategy(
    strategy: ApiImportStrategy,
    appVersion: AppVersion,
): String = ApiStrategyExportCodec.encode(ApiStrategyExportMapper.toExport(strategy, appVersion.value))

/**
 * Creates the strategy in [content] when its name is new. When one of that name exists (the name is unique, so it
 * can't be created) returns its replacement, for the person to confirm before [overwriteApiStrategy].
 */
internal suspend fun importApiStrategy(
    content: String,
    repository: ApiImportStrategyReadRepository,
    importEngine: ImportEngine,
): ApiImportStrategy? {
    val export = ApiStrategyExportCodec.decode(content)
    val strategy = ApiStrategyExportMapper.fromExport(export, ApiImportStrategyId(Uuid.random()), Clock.System.now())
    val existing = repository.getStrategyByName(strategy.name).first()
    if (existing == null) {
        importEngine.createApiStrategy(strategy)
        return null
    }
    return strategy.copy(id = existing.id, createdAt = existing.createdAt)
}

/** Stores [updated] over the strategy of its id, and says whether that changed its configuration. */
internal suspend fun overwriteApiStrategy(
    updated: ApiImportStrategy,
    repository: ApiImportStrategyReadRepository,
    importEngine: ImportEngine,
): Boolean {
    val before = repository.getStrategyById(updated.id).first()
    importEngine.updateApiStrategy(updated)
    return before != null && before.config != updated.config
}
