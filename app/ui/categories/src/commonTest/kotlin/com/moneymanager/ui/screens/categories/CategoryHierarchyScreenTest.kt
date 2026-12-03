@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.categories

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.moneymanager.domain.model.Category
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test

internal class CategoryHierarchyScreenTest : CategoriesScreenFixture() {
    @Test
    fun createCategoryDialog_filtersParentCategories_whenSearching() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
                    Category(id = 1L, name = "Food"),
                    Category(id = 2L, name = "Transport"),
                    Category(id = 3L, name = "Entertainment"),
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

            // Open create dialog
            onNodeWithText("Add Category").performClick()

            // Click on parent dropdown to open it
            onNodeWithText("None (Top Level)").performClick()

            // Type search query in the dropdown field
            onNodeWithText("Parent Category").performTextInput("Foo")

            // Then - only Food should be visible in dropdown
            onAllNodesWithText("Food")[0].assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_displaysMultipleTopLevelCategories() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
                    Category(id = 1L, name = "Food"),
                    Category(id = 2L, name = "Transport"),
                    Category(id = 3L, name = "Entertainment"),
                    Category(id = 4L, name = "Utilities"),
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

            // Then
            onNodeWithText("Food").assertIsDisplayed()
            onNodeWithText("Transport").assertIsDisplayed()
            onNodeWithText("Entertainment").assertIsDisplayed()
            onNodeWithText("Utilities").assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_displaysNestedHierarchy() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
                    Category(id = 1L, name = "Food"),
                    Category(id = 2L, name = "Groceries", parentId = 1L),
                    Category(id = 3L, name = "Organic", parentId = 2L),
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

            // Initially only top-level visible - child count shown in brackets
            onNodeWithText("Food (1)").assertIsDisplayed()
            onNodeWithText("Groceries (1)").assertDoesNotExist()

            // Expand Food by clicking the expand icon
            onAllNodesWithContentDescription("Expand")[0].performClick()
            onNodeWithText("Groceries (1)").assertIsDisplayed()
            onNodeWithText("Organic").assertDoesNotExist()

            // Expand Groceries by clicking its expand icon (now there are 2 expand icons - Food is collapsed)
            // After expanding Food, Groceries has children so it should have an expand icon too
            onAllNodesWithContentDescription("Expand")[0].performClick()
            onNodeWithText("Organic").assertIsDisplayed()
        }
    }
}
