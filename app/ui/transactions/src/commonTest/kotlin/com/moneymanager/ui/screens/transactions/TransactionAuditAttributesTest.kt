@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.moneymanager.ui.screens.transactions

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onNodeWithText
import com.moneymanager.ui.audit.AttributeChange
import com.moneymanager.ui.test.runMoneyManagerComposeUiTest
import kotlin.test.Test

class TransactionAuditAttributesTest {
    @Test
    fun attributeChangesRemainVisibleWhenTheSurroundingAuditUpdates() {
        runMoneyManagerComposeUiTest {
            val revision = mutableStateOf("Original revision")
            val attributes = mutableStateOf(listOf(AttributeChange.Added("Reference", "Original reference")))
            setContent {
                Text(revision.value)
                AttributesSection(attributes.value)
            }

            onNodeWithText("Original revision").assertExists()
            onNodeWithText("Original reference").assertExists()

            runOnIdle { revision.value = "Latest revision" }
            onNodeWithText("Latest revision").assertExists()
            onNodeWithText("Original reference").assertExists()

            runOnIdle { attributes.value = listOf(AttributeChange.Added("Reference", "Latest reference")) }
            onNodeWithText("Latest reference").assertExists()
            onNodeWithText("Original reference").assertDoesNotExist()
        }
    }
}
