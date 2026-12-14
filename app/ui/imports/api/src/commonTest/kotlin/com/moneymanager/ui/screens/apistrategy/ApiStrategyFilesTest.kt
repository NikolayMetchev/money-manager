package com.moneymanager.ui.screens.apistrategy

import com.moneymanager.domain.model.ApiImportStrategyId
import com.moneymanager.domain.model.AppVersion
import com.moneymanager.domain.model.apistrategy.ApiAccountsSource
import com.moneymanager.domain.model.apistrategy.ApiImportStrategy
import com.moneymanager.domain.model.apistrategy.ApiStrategyConfig
import com.moneymanager.test.database.DbTest
import kotlinx.coroutines.flow.first
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlin.uuid.Uuid

class ApiStrategyFilesTest : DbTest() {
    private val strategy =
        ApiImportStrategy(
            id = ApiImportStrategyId(Uuid.random()),
            name = "Example API",
            config =
                ApiStrategyConfig(
                    baseUrl = "https://example.invalid",
                    accounts = ApiAccountsSource.Single("Example account", "example"),
                ),
            createdAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
            updatedAt = Instant.fromEpochMilliseconds(1_700_000_000_000L),
        )

    @Test
    fun anExportedStrategyIsCreatedAndThenOfferedAsAnOverwrite() =
        runDbTest {
            val strategies = repositories.apiImportStrategyRepository
            val engine = repositories.importEngine
            val version = AppVersion("test")

            assertNull(importApiStrategy(encodeApiStrategy(strategy, version), strategies, engine))
            val created = strategies.getAllStrategies().first().single()
            assertEquals(strategy.config, created.config)

            val changed = strategy.copy(config = strategy.config.copy(baseUrl = "https://updated.invalid"))
            val pending = assertNotNull(importApiStrategy(encodeApiStrategy(changed, version), strategies, engine))
            assertEquals(created.id, pending.id)
            assertEquals(
                strategy.config,
                strategies
                    .getAllStrategies()
                    .first()
                    .single()
                    .config,
            )

            assertEquals(true, overwriteApiStrategy(pending, strategies, engine))
            assertEquals(
                changed.config,
                strategies
                    .getAllStrategies()
                    .first()
                    .single()
                    .config,
            )
            assertEquals(false, overwriteApiStrategy(pending, strategies, engine))
        }
}
