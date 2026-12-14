@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.components.imports

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

class StrategyListScreenTest {
    @Test
    fun `deleting asks first and removes only once confirmed`() =
        runMoneyManagerComposeUiTest {
            val deleted = mutableListOf<String>()
            setContent {
                MaterialTheme {
                    ProvideSchemaAwareScope {
                        StrategyListScreen(
                            title = "Strategies",
                            strategies = listOf("Monzo"),
                            actions =
                                StrategyListActions(
                                    name = { it },
                                    details = { listOf("A detail") },
                                    export = { "{}" },
                                    exportSuffix = ".json",
                                    import = {},
                                    delete = { deleted += it },
                                    deleteConsequence = "Gone for good.",
                                ),
                            emptyMessage = "None yet",
                            onBack = {},
                            onBrowseCatalog = {},
                            onEdit = {},
                            onAuditHistory = {},
                        )
                    }
                }
            }
            onNodeWithText("+ New").assertDoesNotExist()

            onNodeWithContentDescription("Delete").performClick()
            onNodeWithText("Gone for good.").assertIsDisplayed()
            assertEquals(emptyList<String>(), deleted)

            onNodeWithText("Delete").performClick()
            waitForIdle()
            assertEquals(listOf("Monzo"), deleted)
        }

    @Test
    fun `an export file is named after the strategy with nothing a path would trip on`() {
        assertEquals("Wise__balance__EUR_.api.json", exportFileName("Wise (balance) EUR/", ".api.json"))
    }
}
