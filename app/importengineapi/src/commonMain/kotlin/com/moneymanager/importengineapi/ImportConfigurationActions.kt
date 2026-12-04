package com.moneymanager.importengineapi

import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.CsvImportStrategyId
import com.moneymanager.domain.model.Source
import com.moneymanager.domain.model.accountmapping.AccountMapping
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.model.csvstrategy.CsvImportStrategy
import com.moneymanager.regex.PortableRegex

/*
 * Convenience ImportEngine extensions mirroring the config/staging/session/settings write repositories,
 * each building a one-item ImportBatch. Callers use these instead of injecting the corresponding write
 * repository, keeping the engine the sole writer. Each create reads its generated id back from the
 * result map under a per-call read-back key derived from the input.
 */

// region Observation decisions

suspend fun ImportEngine.createCsvStrategy(
    strategy: CsvImportStrategy,
    source: Source = Source.Manual,
): CsvImportStrategyId {
    val key = strategy.name
    return requireNotNull(
        import(ImportBatch(csvStrategyMutations = listOf(CsvStrategyMutation.Create(key, strategy, source))))
            .createdCsvStrategyIds[key],
    )
}

suspend fun ImportEngine.updateCsvStrategy(
    strategy: CsvImportStrategy,
    source: Source = Source.Manual,
) {
    import(ImportBatch(csvStrategyMutations = listOf(CsvStrategyMutation.Update(strategy, source))))
}

suspend fun ImportEngine.deleteCsvStrategy(id: CsvImportStrategyId) {
    import(ImportBatch(csvStrategyMutations = listOf(CsvStrategyMutation.Delete(id))))
}

suspend fun ImportEngine.createApiStrategy(
    strategy: ApiImportStrategy,
    source: Source = Source.Manual,
): ApiImportStrategyId {
    val key = strategy.name
    return requireNotNull(
        import(ImportBatch(apiStrategyMutations = listOf(ApiStrategyMutation.Create(key, strategy, source))))
            .createdApiStrategyIds[key],
    )
}

suspend fun ImportEngine.updateApiStrategy(
    strategy: ApiImportStrategy,
    source: Source = Source.Manual,
) {
    import(ImportBatch(apiStrategyMutations = listOf(ApiStrategyMutation.Update(strategy, source))))
}

suspend fun ImportEngine.deleteApiStrategy(id: ApiImportStrategyId) {
    import(ImportBatch(apiStrategyMutations = listOf(ApiStrategyMutation.Delete(id))))
}

suspend fun ImportEngine.createAccountMapping(
    valuePattern: PortableRegex,
    accountId: AccountId,
    strategyId: CsvImportStrategyId? = null,
): Long =
    requireNotNull(
        import(
            ImportBatch(
                accountMappingMutations =
                    listOf(AccountMappingMutation.Create(valuePattern.pattern, valuePattern, accountId, strategyId)),
            ),
        ).createdAccountMappingIds[valuePattern.pattern],
    )

suspend fun ImportEngine.createAccountMappings(mappings: List<AccountMapping>) {
    import(ImportBatch(accountMappingMutations = listOf(AccountMappingMutation.CreateBatch(mappings))))
}

suspend fun ImportEngine.updateAccountMapping(mapping: AccountMapping) {
    import(ImportBatch(accountMappingMutations = listOf(AccountMappingMutation.Update(mapping))))
}

suspend fun ImportEngine.deleteAccountMapping(id: Long) {
    import(ImportBatch(accountMappingMutations = listOf(AccountMappingMutation.Delete(id))))
}
