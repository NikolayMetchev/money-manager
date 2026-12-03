@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.categories

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import com.moneymanager.domain.model.Category
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import dev.mokkery.matcher.any
import dev.mokkery.matcher.matches
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertTrue

internal class CategoryCreateDialogTest : CategoriesScreenFixture() {
    @Test
    fun createCategoryDialog_validatesRequiredFields() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createCategoryRepository(emptyList())

            // When
            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides importEngineFor(repository)) {
                        CategoriesScreen(
                            categoryRepository = repository,
                            currencyRepository = fakeCurrencyRepository,
                        )
                    }
                }
            }

            // Open dialog
            onNodeWithText("Add Category").performClick()

            // Try to create without filling name
            onNodeWithText("Create").performClick()

            // Then
            onNodeWithText("Category name is required").assertIsDisplayed()
        }
    }

    @Test
    fun createCategoryDialog_canBeDismissed() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createCategoryRepository(emptyList())

            // When
            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides importEngineFor(repository)) {
                        CategoriesScreen(
                            categoryRepository = repository,
                            currencyRepository = fakeCurrencyRepository,
                        )
                    }
                }
            }

            // Open dialog
            onNodeWithText("Add Category").performClick()
            onNodeWithText("Create New Category").assertIsDisplayed()

            // Click cancel
            onNodeWithText("Cancel").performClick()

            // Then - dialog should be dismissed
            onNodeWithText("Create New Category").assertDoesNotExist()
        }
    }

    @Test
    fun createCategoryDialog_createsCategory_whenValidInput() {
        runMoneyManagerComposeUiTest {
            // Given
            val repository = createCategoryRepository(emptyList())

            // When
            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides importEngineFor(repository)) {
                        CategoriesScreen(
                            categoryRepository = repository,
                            currencyRepository = fakeCurrencyRepository,
                        )
                    }
                }
            }

            // Open dialog
            onNodeWithText("Add Category").performClick()

            // Enter category name
            onNodeWithText("Category Name").performTextInput("Entertainment")

            // Click create
            onNodeWithText("Create").performClick()
            waitForIdle()

            // Then - dialog should be dismissed and category created
            onNodeWithText("Create New Category").assertDoesNotExist()
            verifySuspend { repository.createCategory(matches { it.name == "Entertainment" }, any()) }
        }
    }

    @Test
    fun createCategoryDialog_showsProgressAndLocksTheForm_whileSaving() {
        runMoneyManagerComposeUiTest {
            // The save waits on this, so the dialog's saving state stays on screen until the test releases it.
            val release = CompletableDeferred<Unit>()
            val repository = createCategoryRepository(emptyList(), beforeCreate = { release.await() })

            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides importEngineFor(repository)) {
                        CategoriesScreen(
                            categoryRepository = repository,
                            currencyRepository = fakeCurrencyRepository,
                        )
                    }
                }
            }

            onNodeWithText("Add Category").performClick()
            onNodeWithText("Category Name").performTextInput("Entertainment")
            onNodeWithText("Create").performClick()

            waitUntilExactlyOneExists(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            onNodeWithText("Create").assertDoesNotExist()
            onNodeWithText("Cancel").assertIsNotEnabled()

            release.complete(Unit)
            waitUntilDoesNotExist(hasText("Create New Category"))
            waitForIdle()
        }
    }

    @Test
    fun createCategoryDialog_showsParentDropdown_withAvailableCategories() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
                    Category(id = Category.UNCATEGORIZED_ID, name = "Uncategorized"),
                    Category(id = 1L, name = "Food"),
                    Category(id = 2L, name = "Transport"),
                )
            val repository = createCategoryRepository(categories)

            // When
            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides importEngineFor(repository)) {
                        CategoriesScreen(
                            categoryRepository = repository,
                            currencyRepository = fakeCurrencyRepository,
                        )
                    }
                }
            }

            // Open dialog
            onNodeWithText("Add Category").performClick()

            // Click on parent dropdown to expand it
            onNodeWithText("None (Top Level)").performClick()

            // Then - should show available categories in the dropdown
            // Use onAllNodesWithText since category names also appear in the tree behind the dialog
            assertTrue(onAllNodesWithText("Food").fetchSemanticsNodes().isNotEmpty())
            assertTrue(onAllNodesWithText("Transport").fetchSemanticsNodes().isNotEmpty())
        }
    }
}
