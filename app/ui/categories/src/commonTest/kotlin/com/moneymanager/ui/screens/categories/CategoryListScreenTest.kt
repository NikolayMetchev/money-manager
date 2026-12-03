@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.categories

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.moneymanager.domain.model.Category
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test

internal class CategoryListScreenTest : CategoriesScreenFixture() {
    @Test
    fun categoriesScreen_displaysEmptyState_whenNoCategories() {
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

            // Then
            onNodeWithText("Your Categories").assertIsDisplayed()
            onNodeWithText("No categories yet. Add your first category!").assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_displaysCategories_whenCategoriesExist() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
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

            // Then
            onNodeWithText("Food").assertIsDisplayed()
            onNodeWithText("Transport").assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_displaysAddCategoryButton() {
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

            // Then
            onNodeWithText("Add Category").assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_displaysUncategorizedCategory() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
                    Category(id = Category.UNCATEGORIZED_ID, name = "Uncategorized"),
                    Category(id = 1L, name = "Food"),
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
            onNodeWithText("Uncategorized").assertIsDisplayed()
            onNodeWithText("Food").assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_displaysChildCount_whenCategoryHasChildren() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
                    Category(id = 1L, name = "Food"),
                    Category(id = 2L, name = "Groceries", parentId = 1L),
                    Category(id = 3L, name = "Restaurants", parentId = 1L),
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

            // Then - child count is shown in brackets after category name
            onNodeWithText("Food (2)").assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_expandsCategory_whenArrowClicked() {
        runMoneyManagerComposeUiTest {
            // Given
            val categories =
                listOf(
                    Category(id = 1L, name = "Food"),
                    Category(id = 2L, name = "Groceries", parentId = 1L),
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

            // Children should not be visible initially
            onNodeWithText("Groceries").assertDoesNotExist()

            // Click on the expand icon (arrow) - content description is "Expand"
            onNodeWithContentDescription("Expand").performClick()

            // Then
            onNodeWithText("Groceries").assertIsDisplayed()
        }
    }

    @Test
    fun categoriesScreen_opensCreateDialog_whenAddCategoryClicked() {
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

            onNodeWithText("Add Category").performClick()

            // Then
            onNodeWithText("Create New Category").assertIsDisplayed()
            onNodeWithText("Category Name").assertIsDisplayed()
            onNodeWithText("Parent Category").assertIsDisplayed()
        }
    }
}
