@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.categories

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.moneymanager.domain.model.Category
import com.moneymanager.presenter.error.ProvideSchemaAwareScope
import com.moneymanager.ui.foundation.LocalImportEngine
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

private const val STEPS = 10

internal class CategoryDragTest : CategoriesScreenFixture() {
    /** Drags [from]'s row onto [onto]'s, in steps: the first movement only gets past the touch slop. */
    private fun ComposeUiTest.drag(
        from: String,
        onto: String,
    ) {
        val start = onNodeWithText(from).fetchSemanticsNode().positionInRoot
        val end = onNodeWithText(onto).fetchSemanticsNode().positionInRoot
        onNodeWithText(from).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy((end - start) / STEPS.toFloat()) }
            up()
        }
        waitForIdle()
    }

    @Test
    fun draggingACategoryOntoAnotherMakesItItsChild() {
        val repository = createCategoryRepository(listOf(Category(id = 1L, name = "Food"), Category(id = 2L, name = "Transport")))
        runMoneyManagerComposeUiTest {
            setContent {
                ProvideSchemaAwareScope {
                    CompositionLocalProvider(LocalImportEngine provides importEngineFor(repository)) {
                        CategoriesScreen(categoryRepository = repository, currencyRepository = fakeCurrencyRepository)
                    }
                }
            }
            waitForIdle()

            drag("Transport", onto = "Food")

            waitUntil(timeoutMillis = 10_000) {
                runBlocking { repository.getAllCategories().first() }.single { it.name == "Transport" }.parentId == 1L
            }
        }
    }
}
