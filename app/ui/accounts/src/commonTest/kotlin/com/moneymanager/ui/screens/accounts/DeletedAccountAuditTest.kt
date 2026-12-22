@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.accounts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.database.di.openDatabaseComponent
import com.moneymanager.domain.model.Account
import com.moneymanager.domain.model.AccountId
import com.moneymanager.domain.model.DbLocation
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.test.database.createTestDatabaseLocation
import com.moneymanager.test.database.createTestDatabaseManager
import com.moneymanager.test.database.deleteTestDatabase
import com.moneymanager.test.database.testSource
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.time.Instant

class DeletedAccountAuditTest {
    @Test
    fun aDeletedAccountShowsItsOpeningDate() {
        var location: DbLocation? = null
        try {
            val (repositories, accountId) =
                runBlocking {
                    val dbLocation = createTestDatabaseLocation().also { location = it }
                    val repositories = openDatabaseComponent(createTestDatabaseManager().openDatabase(dbLocation))
                    val accountId =
                        repositories.accountRepository.createAccount(
                            Account(id = AccountId(0L), name = "Closed", openingDate = Instant.parse("2025-03-10T12:00:00Z")),
                            testSource,
                        )
                    repositories.accountRepository.deleteAccounts(listOf(accountId))
                    repositories to accountId
                }

            runMoneyManagerComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalImportEngine provides repositories.importEngine) {
                        ProvideSchemaAwareScope {
                            AccountAuditScreen(
                                accountId = accountId,
                                auditRepository = repositories.auditRepository,
                                accountRepository = repositories.accountRepository,
                                categoryRepository = repositories.categoryRepository,
                                maintenance = repositories.maintenanceService,
                                onBack = {},
                            )
                        }
                    }
                }

                waitUntilAtLeastOneExists(hasText("2025-03-10"), timeoutMillis = 10000)
            }
        } finally {
            location?.let { deleteTestDatabase(it) }
        }
    }
}
