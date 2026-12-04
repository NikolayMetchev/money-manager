@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.audit

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test

class AuditScreenTest {
    @Test
    fun showsAnErrorWhenHistoryCannotBeLoaded() {
        runMoneyManagerComposeUiTest {
            setContent {
                AuditScreen<Unit>(
                    defaultTitle = "Transfer history",
                    entityTypeName = "transfer",
                    loadKey = Unit,
                    loadData = { error("History unavailable") },
                    diffKey = { 0L },
                    onBack = {},
                    diffCard = {},
                )
            }
            waitUntilAtLeastOneExists(hasText("Failed to load audit history: History unavailable"), timeoutMillis = 5_000)
        }
    }
}
